package com.sora.splineroads.graph;

import java.util.*;

/** A drawn road is the access alignment. Only the receiving surface road is adapted. */
public final class DrawnAccess {
    private static final double TAPER=32, SEPARATOR=.75, STATION_EPS=1e-6;
    private static final String AUX="access_through_";
    public static final String SOCKET="@drawn_access";
    public record Direction(CrossSection.Flow flow,int ground,int access,boolean auxiliary,List<String> reserved) {
        public Direction { reserved=List.copyOf(reserved); }
    }
    public record Reservation(List<Direction> directions,double left,double right,double landing) {
        public Reservation { directions=List.copyOf(directions); }
        public boolean auxiliary(CrossSection.Flow flow){return directions.stream().anyMatch(d->d.flow().permits(flow)&&d.auxiliary());}
    }
    private static CrossSection.Flow reverse(CrossSection.Flow flow){
        return flow==CrossSection.Flow.FORWARD?CrossSection.Flow.REVERSE:flow==CrossSection.Flow.REVERSE?CrossSection.Flow.FORWARD:flow;
    }
    private static double dot(Point3 a,Point3 b){return a.x()*b.x()+a.z()*b.z();}
    private static Point3 forward(RoadRibbon.Station s){return new Point3(s.rightZ(),0,-s.rightX());}
    private static double horizontal(Point3 a,Point3 b){return Math.hypot(a.x()-b.x(),a.z()-b.z());}
    private static boolean motor(CrossSection.Band b){return b.kind()==CrossSection.Kind.MOTOR||b.kind()==CrossSection.Kind.BUS;}
    private static double smooth(double f){f=Math.max(0,Math.min(1,f));return f*f*(3-2*f);}

    /** Compare the physical cross section, independently of its palette name, lamp setting or band IDs. */
    public static boolean sameSpecification(CrossSection drawn,CrossSection target,boolean backwards){
        var a=drawn.bands();var b=target.bands();if(a.size()!=b.size())return false;
        for(int i=0;i<a.size();i++){
            var x=a.get(i);var y=b.get(backwards?b.size()-1-i:i);
            if(x.kind()!=y.kind()||x.direction()!=(backwards?reverse(y.direction()):y.direction())||
                    Math.abs(x.width()-y.width())>1e-6||Math.abs(x.height()-y.height())>1e-6)return false;
        }
        return true;
    }

    public static boolean singleLane(CrossSection profile){
        return LaneTapers.lanes(profile).size()==1&&profile.oneWayFlow()!=CrossSection.Flow.NONE;
    }
    /** A one-lane connection follows the existing port's traffic, independently
     * of whether the player draws from the high road or towards it. */
    public static CrossSection connectionProfile(CrossSection drawn,CrossSection target,boolean backwards){
        if(sameSpecification(drawn,target,backwards))return drawn;
        if(singleLane(drawn)&&singleLane(target)){
            if(backwards){
                var mirrored=mirroredProfile(drawn);
                if(sameSpecification(mirrored,target,true))return mirrored;
            }
            var reversed=TrafficDirections.reverse(drawn);
            if(sameSpecification(reversed,target,backwards))return reversed;
        }
        throw new IllegalArgumentException("连接道路须使用与高架或地道相同规格的横截面");
    }
    private static CrossSection mirroredProfile(CrossSection profile){
        var bands=new ArrayList<CrossSection.Band>();
        for(int i=profile.bands().size()-1;i>=0;i--){
            var b=profile.bands().get(i);
            bands.add(new CrossSection.Band(b.id(),b.kind(),reverse(b.direction()),b.width(),b.height(),b.material(),b.planting(),b.spacing(),b.tactile()));
        }
        var lights=profile.lighting();var side=switch(lights.side()){
            case LEFT->StreetLights.Side.RIGHT;case RIGHT->StreetLights.Side.LEFT;default->lights.side();};
        return new CrossSection(profile.id(),profile.version(),bands,profile.dashedCenter(),profile.markings(),profile.roadClass(),
                profile.medianConversion(),new StreetLights.Config(side,lights.spacing(),lights.sidewalk()),profile.bridge(),profile.speedLimit(),profile.roadName());
    }
    public static boolean mouthBackwards(CrossSection profile,CrossSection.Flow chosen,boolean automatic){
        if(chosen==CrossSection.Flow.NONE)return automatic;
        if(!singleLane(profile))throw new IllegalArgumentException("仅单车道高架或地道可独立选择地面接入方向");
        return chosen!=profile.oneWayFlow();
    }
    /** Move the mouth as a unit; an explicit ground direction also orients its
     * handle. The opposite port and every intermediate control point stay put. */
    public static RoadCurve mouthCurve(RoadCurve curve,boolean groundAtStart,RoadRibbon.Station host,
            Point3 landing,boolean backwards,boolean selectedDirection){
        var endpoint=groundAtStart?curve.start():curve.end();var delta=landing.sub(endpoint);
        var handle=(groundAtStart?curve.out():curve.in()).add(delta);
        if(selectedDirection){
            double length=Math.hypot(handle.x()-landing.x(),handle.z()-landing.z());
            length=Math.max(.25,length);
            double sign=(groundAtStart?1:-1)*(backwards?-1:1);
            handle=new Point3(landing.x()+host.rightZ()*length*sign,handle.y(),landing.z()-host.rightX()*length*sign);
        }
        return groundAtStart?new RoadCurve(landing,handle,curve.in(),curve.end()):
                new RoadCurve(curve.start(),curve.out(),handle,landing);
    }

    /** Directions are expressed in the ground road's own forward frame, including left-hand traffic. */
    public static Reservation reservation(CrossSection ground,CrossSection access,boolean backwards){
        var slots=LaneTapers.lanes(ground);var incoming=LaneTapers.lanes(access);
        if(slots.isEmpty()||incoming.isEmpty())throw new IllegalArgumentException("出入点需要机动车道");
        var result=new ArrayList<Direction>();var chosen=new ArrayList<LaneTapers.Lane>();
        for(var flow:List.of(CrossSection.Flow.FORWARD,CrossSection.Flow.REVERSE)){
            var available=slots.stream().filter(l->l.flow().permits(flow)).sorted(Comparator.comparingDouble(l->Math.abs(l.center()))).toList();
            int count=(int)incoming.stream().filter(l->(backwards?reverse(l.flow()):l.flow()).permits(flow)).count();
            if(count>available.size())throw new IllegalArgumentException((flow==CrossSection.Flow.FORWARD?"正向":"反向")+"连接车道数不能多于地面道路");
            var used=available.subList(0,count);chosen.addAll(used);
            result.add(new Direction(flow,available.size(),count,count>0&&count==available.size(),used.stream().map(LaneTapers.Lane::id).toList()));
        }
        double low=chosen.stream().mapToDouble(l->l.center()-l.width()/2).min().orElseThrow();
        double high=chosen.stream().mapToDouble(l->l.center()+l.width()/2).max().orElseThrow();
        double accessLow=incoming.stream().mapToDouble(l->(backwards?-l.center():l.center())-l.width()/2).min().orElseThrow();
        double accessHigh=incoming.stream().mapToDouble(l->(backwards?-l.center():l.center())+l.width()/2).max().orElseThrow();
        return new Reservation(result,low,high,(low+high-accessLow-accessHigh)/2);
    }
    public static Point3 landing(RoadGraph.Segment host,double station,CrossSection access,boolean backwards){
        return host.ribbon().station(station).at(reservation(host.edge().profile(),access,backwards).landing());
    }
    public static CrossSection baseProfile(CrossSection profile){
        var bands=profile.bands().stream().filter(b->!b.id().startsWith(AUX)).toList();
        if(bands.size()==profile.bands().size())return profile;
        String id=profile.id().endsWith("_access")?profile.id().substring(0,profile.id().length()-7):profile.id();
        return new CrossSection(id,profile.version(),bands,profile.dashedCenter(),profile.markings(),profile.roadClass(),
                profile.medianConversion(),profile.lighting(),profile.bridge(),profile.speedLimit(),profile.roadName());
    }
    private record Part(RoadGraph.Segment road,double from,double to){}
    private record Projection(double station,RoadRibbon.Station row,double error){}
    private static final class Chain {
        final List<Part> parts=new ArrayList<>();final double length;final double mouth;
        Chain(List<RoadGraph.Segment> hosts,RoadGraph.Segment selected,double local){
            var byStart=new HashMap<UUID,RoadGraph.Segment>();var ends=new HashSet<UUID>();
            for(var s:hosts){
                var e=s.edge();
                if(e.profile().roadClass()!=CrossSection.RoadClass.ORDINARY||e.structure().excavated()||e.structure()==RoadGraph.Structure.ELEVATED||
                        e.form()!=null&&e.form().kind()!=RoadForm.Kind.ACCESS_HOST||e.interchange()!=null||!e.rail().sources().isEmpty()||
                        !sameSpecification(baseProfile(e.profile()),baseProfile(selected.edge().profile()),false))
                    throw new IllegalArgumentException("请选择连续普通地面道路的中段");
                if(byStart.put(s.start().id(),s)!=null||!ends.add(s.end().id()))throw new IllegalArgumentException("地面道路在出入点附近存在分叉");
            }
            var first=hosts.stream().filter(s->!ends.contains(s.start().id())).findFirst().orElseThrow(()->new IllegalArgumentException("出入点需要有起终点的地面道路"));
            double offset=0,picked=Double.NaN;var visited=new HashSet<UUID>();
            for(var s=first;s!=null;s=byStart.get(s.end().id())){
                if(!visited.add(s.edge().id()))throw new IllegalArgumentException("地面道路不能循环连接自身");
                double size=s.ribbon().length();
                if(s.edge().id().equals(selected.edge().id())){
                    if(!Double.isFinite(local)||local<0||local>size)throw new IllegalArgumentException("吸附里程已失效");
                    picked=offset+local;
                }
                parts.add(new Part(s,offset,offset+size));offset+=size;
            }
            if(visited.size()!=hosts.size()||!Double.isFinite(picked)||picked<=.05||picked>=offset-.05)
                throw new IllegalArgumentException("另一端需要吸附在地面道路中段");
            length=offset;mouth=picked;
            if(selected.edge().form()!=null)throw new IllegalArgumentException("此处已经有出入点，请选择尚未接入的地面路段");
        }
        RoadRibbon.Station at(double station){
            var p=parts.get(parts.size()-1);for(var candidate:parts)if(station<=candidate.to()){p=candidate;break;}
            var s=p.road().ribbon().station(station-p.from());return new RoadRibbon.Station(s.center(),s.rightX(),s.rightZ(),station,s.widthScale(),s.widening(),s.crossGrade());
        }
        Projection project(Point3 point){
            Projection best=null;
            for(var p:parts){
                var path=p.road().ribbon();double d=Gantries.project(path,point);var row=path.station(d);double error=horizontal(row.center(),point);
                if(best==null||error<best.error())best=new Projection(p.from()+d,row,error);
            }
            return best;
        }
    }
    private record GroundPoint(double station,double lateral,double gap){
        GroundPoint mix(GroundPoint other,double f){return new GroundPoint(station+(other.station-station)*f,lateral+(other.lateral-lateral)*f,gap+(other.gap-gap)*f);}
    }
    private record LaneTarget(double left,double right){}
    private record WallCrest(GroundPoint a,GroundPoint b){}
    /** Project actual pavement edges, including curved/diagonal and wide approaches, onto the receiving alignment. */
    private static final class Corridor {
        final Map<Integer,List<List<GroundPoint>>> bins=new HashMap<>();
        final Map<Integer,List<WallCrest>> wallCrests=new HashMap<>();
        final double low,high,rawLow,rawHigh,mouth,margin;
        final boolean below,entersFromLow;
        final Set<String> joinedDividers;
        final Map<String,LaneTarget> mouthLanes;
        final RoadRibbon.Station mouthFrame,closedFrame;
        final double mouthLeft,mouthRight,mouthCutLeft,mouthCutRight;
        Corridor(Chain chain,List<RoadGraph.Segment> links,boolean below,double clearance,boolean targetAtStart,CrossSection ground,Reservation reserved){
            mouth=chain.mouth;
            this.below=below;
            margin=below?RoadCut.WALL_WIDTH+.25:SEPARATOR;
            var entrance=links.get(targetAtStart?links.size()-1:0);var entrancePath=entrance.ribbon();
            var entranceRow=entrancePath.station(targetAtStart?entrancePath.length():0);var hostRow=chain.at(mouth);
            mouthFrame=hostRow;
            boolean backwards=dot(forward(entranceRow),forward(hostRow))<0;
            var targets=new LinkedHashMap<String,LaneTarget>();
            var linkLanes=LaneTapers.lanes(entrance.edge().profile());
            for(var direction:reserved.directions()){
                var lanes=linkLanes.stream().filter(l->(backwards?reverse(l.flow()):l.flow()).permits(direction.flow()))
                        .sorted(Comparator.comparingDouble(l->Math.abs(lateral(hostRow,entranceRow.at(l.center()))))).toList();
                for(int i=0;i<direction.reserved().size();i++){
                    var lane=lanes.get(i);double a=lateral(hostRow,entranceRow.at(lane.center()-lane.width()/2));
                    double b=lateral(hostRow,entranceRow.at(lane.center()+lane.width()/2));
                    double lo=Math.min(a,b),hi=Math.max(a,b);
                    // Two distinct receiving bands meet one shared throat. Split the mouth, not the band.
                    if(lane.flow()==CrossSection.Flow.BOTH){
                        int slot=i;var partner=reserved.directions().stream().filter(other->other!=direction&&other.reserved().size()>slot).findFirst();
                        if(partner.isPresent()&&!partner.get().reserved().get(i).equals(direction.reserved().get(i))){
                            var ordered=LaneTapers.lanes(ground).stream().map(LaneTapers.Lane::id).toList();
                            if(ordered.indexOf(direction.reserved().get(i))<ordered.indexOf(partner.get().reserved().get(i)))hi=(lo+hi)/2;
                            else lo=(lo+hi)/2;
                        }
                    }
                    targets.merge(direction.reserved().get(i),new LaneTarget(lo,hi),
                            (l,r)->new LaneTarget(Math.min(l.left(),r.left()),Math.max(l.right(),r.right())));
                }
            }
            mouthLanes=Map.copyOf(targets);
            double one=lateral(hostRow,entranceRow.at(-entrance.edge().profile().width()/2));
            double two=lateral(hostRow,entranceRow.at(entrance.edge().profile().width()/2));
            mouthLeft=Math.min(one,two);mouthRight=Math.max(one,two);
            // A matching divider continues directly into the authored slope. Keep
            // its physical width instead of stretching it with the reserved lanes.
            var joined=new HashSet<String>();double hostLeft=-ground.width()/2;
            for(var band:ground.bands()){
                double hostRight=hostLeft+band.width();
                if(band.direction()==CrossSection.Flow.NONE&&hostLeft>reserved.left()&&hostRight<reserved.right()){
                    if(MedianTransitions.nativeDivider(ground,entrance.edge().profile(),band))joined.add(band.id());
                    double linkLeft=-entrance.edge().profile().width()/2;
                    for(var other:entrance.edge().profile().bands()){
                        double linkRight=linkLeft+other.width();
                        double a=lateral(hostRow,entranceRow.at(linkLeft)),b=lateral(hostRow,entranceRow.at(linkRight));
                        if(band.kind()==other.kind()&&Math.abs(band.height()-other.height())<1e-6&&
                                Math.abs(Math.min(a,b)-hostLeft)<.05&&Math.abs(Math.max(a,b)-hostRight)<.05)
                            joined.add(band.id());
                        linkLeft=linkRight;
                    }
                }
                hostLeft=hostRight;
            }
            joinedDividers=Set.copyOf(joined);
            double lo=chain.mouth,hi=chain.mouth;
            for(var link:links)for(var face:RoadEnvelope.decks(link.ribbon(),link.edge().profile(),0)){
                var polygon=new ArrayList<GroundPoint>();
                for(var point:List.of(face.a(),face.b(),face.c())){
                    var projected=chain.project(point);var row=projected.row();var delta=point.sub(row.center());
                    polygon.add(new GroundPoint(projected.station(),delta.x()*row.rightX()+delta.z()*row.rightZ(),(below?-1:1)*delta.y()));
                }
                var clipped=new ArrayList<GroundPoint>();
                for(int i=0;i<polygon.size();i++){
                    var a=polygon.get(i);var b=polygon.get((i+1)%polygon.size());boolean inside=a.gap()<clearance,next=b.gap()<clearance;
                    if(inside)clipped.add(a);
                    if(inside!=next)clipped.add(a.mix(b,(clearance-a.gap())/(b.gap()-a.gap())));
                }
                if(clipped.size()<3)continue;
                double from=clipped.stream().mapToDouble(GroundPoint::station).min().orElseThrow();
                double to=clipped.stream().mapToDouble(GroundPoint::station).max().orElseThrow();
                if(to-from<1e-6)continue;
                lo=Math.min(lo,from);hi=Math.max(hi,to);
                var saved=List.copyOf(clipped);
                for(int i=(int)Math.floor(from)-1;i<=Math.ceil(to)+1;i++)bins.computeIfAbsent(i,k->new ArrayList<>()).add(saved);
            }
            rawLow=lo;rawHigh=hi;
            if(below)for(var link:links){
                var path=link.ribbon();double half=link.edge().profile().width()/2;
                // Even a two-point straight slope can meet a curved host. Its
                // wall projection in host station/lateral space is not linear.
                var wallTicks=new TreeSet<Double>();for(var row:path.stations())wallTicks.add(row.length());
                for(double d=0;d<path.length();d+=1)wallTicks.add(d);
                var wallRows=wallTicks.stream().map(path::station).toList();
                for(int i=1;i<wallRows.size();i++)for(int side:new int[]{-1,1}){
                    var a=wallRows.get(i-1);var b=wallRows.get(i);
                    var outerA=a.at(side*half).add(new Point3(a.rightX(),0,a.rightZ()).mul(side*RoadCut.WALL_WIDTH));
                    var outerB=b.at(side*half).add(new Point3(b.rightX(),0,b.rightZ()).mul(side*RoadCut.WALL_WIDTH));
                    var pa=chain.project(outerA);var pb=chain.project(outerB);
                    var crest=new WallCrest(new GroundPoint(pa.station(),lateral(pa.row(),outerA),0),
                            new GroundPoint(pb.station(),lateral(pb.row(),outerB),0));
                    double from=Math.min(pa.station(),pb.station()),to=Math.max(pa.station(),pb.station());
                    if(to-from<=STATION_EPS||to<lo-1||from>hi+1)continue;
                    for(int bin=(int)Math.floor(from);bin<=Math.ceil(to);bin++)
                        wallCrests.computeIfAbsent(bin,k->new ArrayList<>()).add(crest);
                }
            }
            boolean nearLow=chain.mouth<=(lo+hi)/2;
            entersFromLow=nearLow;
            low=Math.max(0,lo-(nearLow?0:1.25));high=Math.min(chain.length,hi+(nearLow?1.25:0));
            var mouthBounds=bounds(mouth,reserved);mouthCutLeft=mouthBounds[0];mouthCutRight=mouthBounds[1];
            closedFrame=chain.at(entersFromLow?high:low);
        }
        double mouthWeight(double station){
            double along=(station-mouth)*(entersFromLow?1:-1);
            double span=along<=0?TAPER:Math.max(.001,entersFromLow?high-mouth:mouth-low);
            return smooth(1-Math.abs(along)/span);
        }
        private static double lateral(RoadRibbon.Station row,Point3 point){
            var delta=point.sub(row.center());return delta.x()*row.rightX()+delta.z()*row.rightZ();
        }
        double[] bounds(double station,Reservation reserved){
            double at=Math.max(rawLow,Math.min(rawHigh,station));
            double left=reserved.left(),right=reserved.right();
            // A metre of longitudinal margin covers the interpolated receiving ribbon between samples.
            for(var poly:bins.getOrDefault((int)Math.floor(at),List.of())){
                for(int i=0;i<poly.size();i++){
                    var a=poly.get(i);var b=poly.get((i+1)%poly.size());
                    if(a.station()>=at-1&&a.station()<=at+1){left=Math.min(left,a.lateral()-margin);right=Math.max(right,a.lateral()+margin);}
                    for(double s:new double[]{at-1,at,at+1})if((s-a.station())*(s-b.station())<=0&&Math.abs(b.station()-a.station())>1e-9){
                        double x=a.lateral()+(b.lateral()-a.lateral())*(s-a.station())/(b.station()-a.station());
                        left=Math.min(left,x-margin);right=Math.max(right,x+margin);
                    }
                }
            }
            return new double[]{left,right};
        }
        /** Outer wall crest in the same host frame as the opening. The gap left
         * by the conservative corridor is paved, without covering the trench. */
        double wallCrest(double station,int side){
            double at=Math.max(rawLow,Math.min(rawHigh,station));
            double result=side<0?Double.POSITIVE_INFINITY:Double.NEGATIVE_INFINITY;
            for(var crest:wallCrests.getOrDefault((int)Math.floor(at),List.of())){
                var a=crest.a();var b=crest.b();
                if(at<Math.min(a.station(),b.station())-STATION_EPS||at>Math.max(a.station(),b.station())+STATION_EPS)continue;
                double f=Math.max(0,Math.min(1,(at-a.station())/(b.station()-a.station())));
                double lateral=a.lateral()+(b.lateral()-a.lateral())*f;
                result=side<0?Math.min(result,lateral):Math.max(result,lateral);
            }
            return result;
        }
    }
    private record Section(CrossSection profile,Map<String,Double> originalLeft,Set<String> auxiliary,double oldWidth){}
    private static Section section(CrossSection source,Reservation reservation){
        var oldLeft=new HashMap<String,Double>();double x=-source.width()/2;
        for(var b:source.bands()){oldLeft.put(b.id(),x);x+=b.width();}
        var bands=new ArrayList<CrossSection.Band>();var extra=new HashSet<String>();
        var positions=new HashMap<Integer,CrossSection.Band>();
        for(var direction:reservation.directions())if(direction.auxiliary()){
            var lanes=LaneTapers.lanes(source).stream().filter(l->l.flow().permits(direction.flow())).toList();
            var outer=lanes.stream().max(Comparator.comparingDouble(l->Math.abs(l.center()))).orElseThrow();
            int index=0;while(!source.bands().get(index).id().equals(outer.id()))index++;
            var band=source.bands().get(index);String id=AUX+direction.flow().name().toLowerCase(Locale.ROOT);
            var added=new CrossSection.Band(id,CrossSection.Kind.MOTOR,direction.flow(),band.width(),band.height(),band.material());
            positions.put(outer.center()<0||outer.flow()==CrossSection.Flow.BOTH&&direction.flow()==CrossSection.Flow.REVERSE?index:index+1,added);extra.add(id);
        }
        for(int i=0;i<=source.bands().size();i++){
            if(positions.containsKey(i))bands.add(positions.get(i));
            if(i<source.bands().size())bands.add(source.bands().get(i));
        }
        var profile=extra.isEmpty()?source:new CrossSection(source.id()+"_access",source.version(),bands,source.dashedCenter(),source.markings(),
                source.roadClass(),source.medianConversion(),source.lighting(),source.bridge(),source.speedLimit(),source.roadName());
        return new Section(profile,Map.copyOf(oldLeft),Set.copyOf(extra),source.width());
    }
    private static RoadRibbon.Widening mapping(Section section,Reservation reserved,double extraFactor,double shiftFactor,double leftShift,double rightShift,
            Set<String> joined,Map<String,LaneTarget> targets,double mouthWeight){
        var profile=section.profile();double from=-profile.width()/2;
        double leftExtra=0;
        for(var b:profile.bands())if(section.auxiliary().contains(b.id())){
            var lane=LaneTapers.lanes(profile).stream().filter(l->l.id().equals(b.id())).findFirst().orElseThrow();
            if(lane.center()<0)leftExtra+=b.width()*extraFactor;
        }
        double to=-section.oldWidth()/2-leftExtra;var points=new ArrayList<RoadRibbon.Lateral>();var originals=new ArrayList<Double>();
        originals.add(to);
        points.add(new RoadRibbon.Lateral(from,shift(to,reserved,shiftFactor,leftShift,rightShift)));
        for(var b:profile.bands()){
            if(joined.contains(b.id()))points.set(points.size()-1,new RoadRibbon.Lateral(from,to));
            from+=b.width();to+=b.width()*(section.auxiliary().contains(b.id())?extraFactor:1);
            points.add(new RoadRibbon.Lateral(from,joined.contains(b.id())?to:shift(to,reserved,shiftFactor,leftShift,rightShift)));
            originals.add(to);
        }
        // The corridor's outer cut includes shoulder and guard space. Interior
        // lane boundaries meet the authored link instead of being stretched to
        // that cut, while the central band tapers with the same mapping.
        for(int i=0;i<profile.bands().size();i++){
            var b=profile.bands().get(i);var target=targets.get(b.id());if(target==null)continue;
            double original=section.originalLeft().get(b.id());
            if(original>reserved.left()+1e-7)
                points.set(i,new RoadRibbon.Lateral(points.get(i).from(),originals.get(i)+(target.left()-originals.get(i))*mouthWeight));
            if(original+b.width()<reserved.right()-1e-7)
                points.set(i+1,new RoadRibbon.Lateral(points.get(i+1).from(),originals.get(i+1)+(target.right()-originals.get(i+1))*mouthWeight));
        }
        return new RoadRibbon.Widening(-profile.width()/2,profile.width()/2,0,0,1,points);
    }
    private static double shift(double x,Reservation r,double factor,double left,double right){
        double f=Math.max(0,Math.min(1,(x-r.left())/(r.right()-r.left())));
        return x+factor*(f*right-(1-f)*left);
    }
    private static double weight(double d,double low,double high,double begin,double end){
        if(d<low)return smooth((d-begin)/Math.max(.001,low-begin));
        if(d>high)return smooth((end-d)/Math.max(.001,end-high));
        return 1;
    }

    public static List<RoadGraph.Segment> plan(List<RoadGraph.Segment> hosts,RoadGraph.Segment selected,double local,
            RoadGraph.Segment target,UUID endpoint,List<RoadGraph.Segment> drawn,UUID owner){
        return plan(hosts,selected,local,target,endpoint,drawn,owner,CrossSection.Flow.NONE);
    }
    public static List<RoadGraph.Segment> plan(List<RoadGraph.Segment> hosts,RoadGraph.Segment selected,double local,
            RoadGraph.Segment target,UUID endpoint,List<RoadGraph.Segment> drawn,UUID owner,CrossSection.Flow groundFlow){
        if(drawn.isEmpty())throw new IllegalArgumentException("请先绘制连接道路");
        var chain=new Chain(hosts,selected,local);var first=drawn.get(0);var last=drawn.get(drawn.size()-1);
        boolean targetAtStart=first.start().id().equals(endpoint),targetAtEnd=last.end().id().equals(endpoint);
        if(targetAtStart==targetAtEnd)throw new IllegalArgumentException("连接道路的一端需要吸附高架或地道尽头");
        boolean targetStarts=target.start().id().equals(endpoint);
        var port=targetStarts?target.start():target.end();
        if(!port.id().equals(endpoint)||!target.edge().rail().sources().isEmpty())throw new IllegalArgumentException("高架或地道端点无效");
        var contact=targetAtStart?first:last;var contactTangent=contact.curve().tangent(targetAtStart?0:1);
        var connectedProfile=connectionProfile(contact.edge().profile(),target.edge().profile(),dot(contactTangent,target.curve().tangent(targetStarts?0:1))<0);
        if(!connectedProfile.equals(contact.edge().profile())){
            drawn=drawn.stream().map(s->new RoadGraph.Segment(s.start(),s.end(),s.edge().withProfile(connectedProfile))).toList();
            first=drawn.get(0);last=drawn.get(drawn.size()-1);contact=targetAtStart?first:last;
        }
        var groundEnd=targetAtStart?last.end():first.start();var mouthRoad=targetAtStart?last:first;
        var mouthTangent=mouthRoad.curve().tangent(targetAtStart?1:0);
        boolean reversed=mouthBackwards(mouthRoad.edge().profile(),groundFlow,dot(mouthTangent,forward(chain.at(chain.mouth)))<0);
        var reserved=reservation(selected.edge().profile(),mouthRoad.edge().profile(),reversed);
        var landing=chain.at(chain.mouth).at(reserved.landing());
        if(groundEnd.position().distance(landing)>1.75)throw new IllegalArgumentException("连接端未吸附到对应方向的地面车道，请重新点选地面道路");
        double height=port.position().y()-landing.y();boolean below=height<0;
        if(Math.abs(height)<.5||(below?(!target.edge().structure().excavated()&&target.edge().structure()!=RoadGraph.Structure.AUTO):
                (target.edge().structure()!=RoadGraph.Structure.ELEVATED&&target.edge().structure()!=RoadGraph.Structure.AUTO)))
            throw new IllegalArgumentException("连接目标须是有高差的高架或地道端头");
        var links=new ArrayList<>(drawn);var snapped=groundEnd.moved(landing);var delta=landing.sub(groundEnd.position());
        var mouthShape=mouthCurve(mouthRoad.curve(),!targetAtStart,chain.at(chain.mouth),landing,reversed,groundFlow!=CrossSection.Flow.NONE);
        if(targetAtStart)links.set(links.size()-1,mouthRoad.reshaped(mouthRoad.start(),snapped,mouthShape.out(),mouthShape.in()));
        else links.set(0,mouthRoad.reshaped(snapped,mouthRoad.end(),mouthShape.out(),mouthShape.in()));
        UUID group=UUID.randomUUID();
        var targetPath=target.ribbon();var targetFrame=targetPath.station(targetStarts?0:targetPath.length());
        for(int i=0;i<links.size();i++){
            var road=links.get(i);var path=road.ribbon();var rows=new ArrayList<RoadForm.Row>();
            if(targetAtStart?i==links.size()-1:i==0)
                path=MedianTransitions.nativeLink(path,road.edge().profile(),!targetAtStart,selected.edge().profile(),!below);
            for(int j=0;j<path.stations().size();j++){
                var row=path.stations().get(j);RoadRibbon.Station joined=null;double direction=1;
                if(i==0&&j==0)joined=targetAtStart?targetFrame:chain.at(chain.mouth);
                if(i==links.size()-1&&j==path.stations().size()-1)joined=targetAtStart?chain.at(chain.mouth):targetFrame;
                if(joined!=null)direction=dot(road.curve().tangent(j==0?0:1),forward(joined))<0?-1:1;
                // Use the actual connected section frame, not the final polygon chord's approximate bearing.
                rows.add(new RoadForm.Row(row.center().sub(road.start().position()),joined==null?row.rightX():joined.rightX()*direction,
                        joined==null?row.rightZ():joined.rightZ()*direction,road.edge().profile().width()*row.widthScale(),row.widening(),0));
            }
            links.set(i,new RoadGraph.Segment(road.start(),road.end(),road.edge().withForm(new RoadForm(group,RoadForm.Kind.ACCESS_LINK,rows,List.of()))));
        }
        double required=Math.max(Math.max(selected.edge().clearance(),contact.edge().clearance()),below?RoadCut.HEADROOM:0)
                +RoadEnvelope.THICKNESS+.5;
        var corridor=new Corridor(chain,links,below,required,targetAtStart,selected.edge().profile(),reserved);
        double low=corridor.low,high=corridor.high;
        if(high-low<.05)throw new IllegalArgumentException("连接道路没有有效的地面接入范围");
        var shape=section(selected.edge().profile(),reserved);
        // Complete a new through lane before reaching the physical fork, rather
        // than asking drivers to enter a still-growing triangular sliver.
        double lead=shape.profile().bands().stream().filter(b->shape.auxiliary().contains(b.id())).mapToDouble(b->b.width()*3).max().orElse(0);
        double begin=Math.max(0,low-TAPER-lead),end=Math.min(chain.length,high+TAPER+lead);
        for(var part:chain.parts)if(part.road().edge().form()!=null&&part.to()>begin&&part.from()<end)
            throw new IllegalArgumentException("连接范围与已有出入点重叠，请在另一段地面道路上接入");
        var result=new ArrayList<RoadGraph.Segment>();
        for(var part:chain.parts){
            var cuts=new TreeSet<Double>();
            for(double point:new double[]{begin,low-lead,low,chain.mouth,high,high+lead,end})if(point>part.from()+.001&&point<part.to()-.001)cuts.add(point-part.from());
            var pieces=cuts.isEmpty()?List.of(part.road()):RoadJunctions.splitAtMeters(part.road(),cuts.stream().mapToDouble(Double::doubleValue).toArray());
            double offset=part.from();
            for(var road:pieces){
                double length=road.ribbon().length();
                if(offset+length<=begin+.0001||offset>=end-.0001){result.add(road);offset+=length;continue;}
                result.add(hostForm(road,offset,shape,reserved,low,high,begin,end,lead,corridor,group));
                offset+=length;
            }
        }
        // A socket retains the host centreline while connecting a one-sided or asymmetric landing to its real cut node.
        var center=chain.at(chain.mouth).center();
        var junction=result.stream().flatMap(s->java.util.stream.Stream.of(s.start(),s.end()))
                .min(Comparator.comparingDouble(n->n.position().distance(center))).orElseThrow();
        if(junction.position().distance(center)>.1)throw new IllegalStateException("出入点接点未正确分割");
        var arms=result.stream().filter(s->s.start().id().equals(junction.id())||s.end().id().equals(junction.id())).toList();
        if(arms.size()!=2)throw new IllegalStateException("出入点接点缺少地面道路两侧");
        var ports=arms.stream().map(s->s.start().id().equals(junction.id())?s.edge().startPort():s.edge().endPort()).toList();
        var socket=new RoadGraph.LaneSocket(junction.id(),SOCKET,ports.get(0),ports.get(1),0);
        snapped=new RoadGraph.Node(snapped.id(),snapped.position(),snapped.rules(),socket,snapped.signals(),snapped.curveCut());
        var mouthLink=links.get(targetAtStart?links.size()-1:0);
        var attached=targetAtStart?mouthLink.reshaped(mouthLink.start(),snapped,mouthLink.edge().out(),mouthLink.edge().in()):
                mouthLink.reshaped(snapped,mouthLink.end(),mouthLink.edge().out(),mouthLink.edge().in());
        links.set(targetAtStart?links.size()-1:0,new RoadGraph.Segment(attached.start(),attached.end(),attached.edge().withForm(mouthLink.edge().form())));
        double mouthPhase=selected.edge().paintPhase()+local;
        if(reversed)mouthPhase=3-mouthPhase;
        double linkPhase=mouthPhase-(targetAtStart?links.stream().mapToDouble(r->r.ribbon().length()).sum():0);
        for(var link:links){
            var edge=link.edge();
            var structure=below?target.edge().structure().excavated()?target.edge().structure():RoadGraph.Structure.EXCAVATION:RoadGraph.Structure.AUTO;
            edge=edge.withStructure(structure).withStreetLights(List.of()).withPaintPhase(linkPhase);
            result.add(new RoadGraph.Segment(link.start(),link.end(),edge));
            linkPhase+=link.ribbon().length();
        }
        return List.copyOf(result);
    }
    private static RoadGraph.Segment hostForm(RoadGraph.Segment original,double offset,Section section,Reservation reserved,
            double low,double high,double begin,double end,double lead,Corridor corridor,UUID group){
        var profile=section.profile();var origin=original.start().position();var raw=original.ribbon();
        var ticks=new TreeSet<Double>();ticks.add(0d);ticks.add(raw.length());
        for(var row:raw.stations())addStation(ticks,row.length(),raw.length());
        for(double d=0;d<raw.length();d+=1)addStation(ticks,d,raw.length());
        for(double global:new double[]{low,high,begin,end,low-lead,high+lead})
            if(global>offset&&global<offset+raw.length())addStation(ticks,global-offset,raw.length());
        var rows=new ArrayList<RoadForm.Row>();var stations=new ArrayList<RoadRibbon.Station>();
        for(double d:ticks){
            var base=raw.station(d);var bounds=corridor.bounds(offset+d,reserved);
            var map=mapping(section,reserved,weight(offset+d,low-lead,high+lead,begin,end),
                    weight(offset+d,low,high,Math.max(begin,low-TAPER),Math.min(end,high+TAPER)),
                    Math.max(0,reserved.left()-bounds[0]),Math.max(0,bounds[1]-reserved.right()),corridor.joinedDividers,corridor.mouthLanes,corridor.mouthWeight(offset+d));
            double width=map.offset(profile.width()/2)-map.offset(-profile.width()/2);
            rows.add(new RoadForm.Row(base.center().sub(origin),base.rightX(),base.rightZ(),width,map,0));
            stations.add(new RoadRibbon.Station(base.center(),base.rightX(),base.rightZ(),d,width/profile.width(),map,base.crossGrade()));
        }
        double cutLeft=canonical(profile,section,reserved.left(),true),cutRight=canonical(profile,section,reserved.right(),false);
        // Only an incompatible raised divider needs a paved seam before the
        // slope. Half a metre covers a body straddling the joint; matching green
        // dividers stay continuous, independent of slope length or inclination.
        var lowered=new ArrayList<RoadRibbon.CurbRamp>();var gaps=new ArrayList<RoadForm.MedianGap>();
        addGap(gaps,low-offset,high-offset,raw.length(),cutLeft,cutRight);
        double lateral=-profile.width()/2;
        for(var band:profile.bands()){
            double right=lateral+band.width(),center=(lateral+right)/2;
            if(center>cutLeft&&center<cutRight&&band.direction()==CrossSection.Flow.NONE&&!corridor.joinedDividers.contains(band.id())){
                double clearingFrom=(corridor.entersFromLow?Math.min(low,corridor.mouth-.5):low)-offset;
                double clearingTo=(corridor.entersFromLow?high:Math.max(high,corridor.mouth+.5))-offset;
                lowered.add(new RoadRibbon.CurbRamp(lateral,right,clearingFrom,clearingTo,band.height(),true));
                addGap(gaps,clearingFrom,clearingTo,raw.length(),lateral,right);
            }
            lateral=right;
        }
        var path=new RoadRibbon(stations,List.of(),lowered);var edge=original.edge().withProfile(profile).withStreetLights(List.of());
        var road=new RoadGraph.Segment(original.start(),original.end(),edge);
        var masks=new HashMap<Integer,List<RoadEnvelope.Deck>>();
        for(int i=1;i<stations.size();i++){
            var a=stations.get(i-1);var b=stations.get(i);double mid=offset+(a.length()+b.length())/2;
            if(mid<low||mid>high)continue;
            masks.put(i,List.of(new RoadEnvelope.Deck(a.at(cutLeft),a.at(cutRight),b.at(cutRight),0,i),
                    new RoadEnvelope.Deck(a.at(cutLeft),b.at(cutRight),b.at(cutLeft),0,i)));
        }
        var guidance=AccessMarkings.build(origin,path,offset,guidanceWedges(profile,reserved,cutLeft,cutRight,begin,end,corridor));
        var nativeFaces=new JunctionFaces(path,profile,RoadPaint.strips(road,path,path),masks,List.of(),guidance.masks());
        var faces=new ArrayList<RoadForm.Face>();
        for(var q:nativeFaces.quads()){
            var layer=q.layer()==JunctionFaces.Layer.PAINT?RoadForm.Layer.PAINT:q.layer()==JunctionFaces.Layer.WALL?RoadForm.Layer.WALL:RoadForm.Layer.DECK;
            quad(faces,origin,q.a(),q.b(),q.c(),q.d(),layer,q.color(),q.material(),0);
        }
        double from=Math.max(0,low-offset),to=Math.min(raw.length(),high-offset);
        if(to>from+1e-7){
            for(int i=1;i<stations.size();i++){
                var a=stations.get(i-1);var b=stations.get(i);double mid=(a.length()+b.length())/2;
                if(mid<from||mid>to)continue;
                for(double x:new double[]{cutLeft,cutRight}){
                    // A narrow curb and rail protect the remaining through lane beside the access slot.
                    var pa=a.at(x);var pb=b.at(x);var right=new Point3(a.rightX(),0,a.rightZ());
                    if(corridor.below)accessLedge(faces,origin,a,b,offset,x,x==cutLeft?-1:1,corridor);
                    prism(faces,origin,pa,pb,right,.20,.16,0,RoadForm.Layer.WALL);
                    accessRail(faces,origin,a,b,offset,x,corridor.mouth);
                    boolean terminal=Math.min(Math.abs(offset+a.length()-corridor.mouth),
                            Math.abs(offset+b.length()-corridor.mouth))<.55;
                    if(!terminal&&Math.floor((offset+a.length())/4)!=Math.floor((offset+b.length())/4))
                        prism(faces,origin,pa,pa.add(forward(a).mul(.10)),right,.10,.67,.13,RoadForm.Layer.METAL);
                }
            }
        }
        faces.addAll(guidance.faces());
        double closed=corridor.entersFromLow?high:low,local=closed-offset;
        if(local>=-1e-7&&local<raw.length()-1e-7){
            var row=path.station(Math.max(0,local));var a=row.at(cutLeft);var b=row.at(cutRight);
            var along=forward(row);
            prism(faces,origin,a,b,along,.20,.16,0,RoadForm.Layer.WALL);
            prism(faces,origin,a,b,along,.09,.12,.72,RoadForm.Layer.METAL);
            double span=a.distance(b);int posts=Math.max(1,(int)Math.ceil(span/4));
            for(int i=0;i<=posts;i++){
                var p=a.mix(b,i/(double)posts);
                prism(faces,origin,p,p.add(new Point3(row.rightX(),0,row.rightZ()).mul(.10)),along,.10,.67,.13,RoadForm.Layer.METAL);
            }
        }
        var form=new RoadForm(group,RoadForm.Kind.ACCESS_HOST,rows,faces,null,gaps);
        return new RoadGraph.Segment(road.start(),road.end(),edge.withForm(form));
    }
    /** A closed beam bends down into the curb over its last half metre. The
     * terminal is part of the beam itself, rather than a free end past a post. */
    private static void accessRail(List<RoadForm.Face> faces,Point3 origin,RoadRibbon.Station a,RoadRibbon.Station b,
            double offset,double cut,double mouth){
        double first=Math.abs(offset+a.length()-mouth),last=Math.abs(offset+b.length()-mouth);
        var pa=a.at(cut);var pb=b.at(cut);var right=new Point3(a.rightX(),0,a.rightZ());
        if(Math.min(first,last)>=.55){prism(faces,origin,pa,pb,right,.09,.12,.72,RoadForm.Layer.METAL);return;}
        var ticks=new TreeSet<Double>();ticks.add(0d);ticks.add(1d);
        if(Math.abs(last-first)>STATION_EPS)for(double distance:new double[]{.12,.25,.40,.55}){
            double t=(distance-first)/(last-first);if(t>0&&t<1)ticks.add(t);
        }
        double previous=0;
        for(double to:ticks.tailSet(0d,false)){
            double liftA=.08+.64*smooth(Math.min(1,(first+(last-first)*previous)/.55));
            double liftB=.08+.64*smooth(Math.min(1,(first+(last-first)*to)/.55));
            prism(faces,origin,pa.mix(pb,previous).add(new Point3(0,liftA,0)),
                    pa.mix(pb,to).add(new Point3(0,liftB,0)),right,.09,.12,0,RoadForm.Layer.METAL);
            previous=to;
        }
    }
    private static void accessLedge(List<RoadForm.Face> faces,Point3 origin,RoadRibbon.Station a,RoadRibbon.Station b,
            double offset,double cut,int side,Corridor corridor){
        var pa=a.at(cut);var pb=b.at(cut);
        double wallA=corridor.wallCrest(offset+a.length(),side),wallB=corridor.wallCrest(offset+b.length(),side);
        if(!Double.isFinite(wallA)||!Double.isFinite(wallB))return;
        var rightA=new Point3(a.rightX(),0,a.rightZ());var rightB=new Point3(b.rightX(),0,b.rightZ());
        double atA=dot(pa.sub(a.center()),rightA),atB=dot(pb.sub(b.center()),rightB);
        // Meet the outer wall crest exactly. Even a 2.5 cm overlap makes
        // the excavation survey lower the entire 1.6 m retaining cap below the
        // host slab; shallow entrance spans then lose their wall altogether.
        double widthA=Math.max(0,-side*(wallA-atA)),widthB=Math.max(0,-side*(wallB-atB));
        var innerA=pa.add(rightA.mul(-side*widthA));var innerB=pb.add(rightB.mul(-side*widthB));
        var down=new Point3(0,-RoadEnvelope.THICKNESS,0);
        quad(faces,origin,pa,pb,innerB,innerA,RoadForm.Layer.DECK,0xffffff,"splineroads:road/asphalt",0);
        quad(faces,origin,pa.add(down),innerA.add(down),innerB.add(down),pb.add(down),RoadForm.Layer.WALL,0x878787,"minecraft:smooth_stone",0);
        quad(faces,origin,innerA.add(down),innerB.add(down),innerB,innerA,RoadForm.Layer.WALL,0xa9a9a9,"minecraft:smooth_stone",0);
    }
    private static void addGap(List<RoadForm.MedianGap> gaps,double from,double to,double length,double left,double right){
        if(to<=STATION_EPS||from>=length-STATION_EPS||to-from<=STATION_EPS)return;
        gaps.add(new RoadForm.MedianGap(from<=STATION_EPS?-1e-5:from,to>=length-STATION_EPS?length+1e-5:to,left,right));
    }
    /** The split curve and the accumulated host chain can differ by a few ULPs.
     * Such duplicate cuts must never create a full-height, zero-length wall or planter. */
    private static void addStation(TreeSet<Double> ticks,double distance,double length){
        double d=distance<=STATION_EPS?0:length-distance<=STATION_EPS?length:distance;
        var before=ticks.floor(d);var after=ticks.ceiling(d);
        if(before!=null&&d-before<=STATION_EPS||after!=null&&after-d<=STATION_EPS)return;
        ticks.add(d);
    }
    /** Paint is derived from the same two physical cut boundaries as the guard and pavement. */
    private static List<AccessMarkings.Wedge> guidanceWedges(CrossSection profile,Reservation reserved,
            double left,double right,double begin,double end,Corridor corridor){
        var result=new ArrayList<AccessMarkings.Wedge>();double sign=corridor.entersFromLow?1:-1;
        for(int side:new int[]{-1,1}){
            double canonical=side<0?left:right;
            double edge=side<0?corridor.mouthLeft:corridor.mouthRight;
            double at=side<0?corridor.mouthCutLeft:corridor.mouthCutRight;
            double gap=edge-at;if(Math.abs(gap)<.12)continue;
            double length=Math.min(8,Math.max(3,Math.abs(gap)*6));
            result.add(new AccessMarkings.Wedge(corridor.mouth-sign*length,corridor.mouth,
                    canonical,gap,false,corridor.mouthFrame,at));
        }
        // The far end of an access opening is a closed carriageway, approached
        // by only one traffic direction. Guide that direction out to its retained
        // ground lane before the transverse guard; keep the leaving direction open.
        var flow=corridor.entersFromLow?CrossSection.Flow.REVERSE:CrossSection.Flow.FORWARD;
        var reservedIds=reserved.directions().stream().filter(d->d.flow().permits(flow))
                .flatMap(d->d.reserved().stream()).collect(java.util.stream.Collectors.toSet());
        var lanes=LaneTapers.lanes(profile);
        var blocked=lanes.stream().filter(l->reservedIds.contains(l.id())).toList();
        if(!blocked.isEmpty()){
            double center=blocked.stream().mapToDouble(LaneTapers.Lane::center).average().orElseThrow();
            var remaining=lanes.stream().filter(l->l.flow().permits(flow)&&!reservedIds.contains(l.id()))
                    .min(Comparator.comparingDouble(l->Math.abs(l.center()-center))).orElse(null);
            if(remaining!=null){
                double side=Math.signum(remaining.center()-center);
                double inner=side>0?blocked.stream().mapToDouble(l->l.center()-l.width()/2).min().orElseThrow():
                        blocked.stream().mapToDouble(l->l.center()+l.width()/2).max().orElseThrow();
                double outer=side>0?right:left;inner+=side*.14;outer-=side*.14;
                double closed=corridor.entersFromLow?corridor.high:corridor.low;
                double available=corridor.entersFromLow?end-closed:closed-begin;
                double length=Math.min(available,Math.min(64,Math.max(24,Math.abs(outer-inner)*4)));
                if(length>2&&side*(outer-inner)>.25)
                    result.add(new AccessMarkings.Wedge(closed+sign*length,closed+sign*.22,
                            inner,outer,true,corridor.closedFrame,0));
            }
        }
        return List.copyOf(result);
    }
    private static double canonical(CrossSection profile,Section section,double old,boolean lower){
        double x=-profile.width()/2;
        for(var b:profile.bands()){
            if(!section.auxiliary().contains(b.id())){
                double original=section.originalLeft().get(b.id());
                if(old>=original-1e-7&&old<=original+b.width()+1e-7){
                    if(lower&&Math.abs(old-original-b.width())<1e-7){x+=b.width();continue;}
                    return x+Math.max(0,Math.min(b.width(),old-original));
                }
            }
            x+=b.width();
        }
        return x;
    }
    private static void prism(List<RoadForm.Face> faces,Point3 origin,Point3 a,Point3 b,Point3 right,double width,double height,double lift,RoadForm.Layer layer){
        var side=right.mul(width/2);var up=new Point3(0,lift,0);var h=new Point3(0,height,0);
        var p=List.of(a.sub(side).add(up),a.add(side).add(up),b.add(side).add(up),b.sub(side).add(up));
        int color=layer==RoadForm.Layer.METAL?0xffb7bfc0:0xffb9b9ae;
        quad(faces,origin,p.get(0).add(h),p.get(1).add(h),p.get(2).add(h),p.get(3).add(h),layer,color,"",height);
        for(int i=0;i<4;i++)quad(faces,origin,p.get(i),p.get((i+1)%4),p.get((i+1)%4).add(h),p.get(i).add(h),layer,color,"",0);
    }
    private static void quad(List<RoadForm.Face> faces,Point3 origin,Point3 a,Point3 b,Point3 c,Point3 d,RoadForm.Layer layer,int color,String material,double depth){
        faces.add(new RoadForm.Face(a.sub(origin),b.sub(origin),c.sub(origin),color,layer,depth,material));
        if(!d.equals(c))faces.add(new RoadForm.Face(a.sub(origin),c.sub(origin),d.sub(origin),color,layer,depth,material));
    }
    private DrawnAccess(){}
}
