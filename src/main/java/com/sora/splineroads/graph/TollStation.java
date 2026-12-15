package com.sora.splineroads.graph;

import java.util.*;
import static com.sora.splineroads.graph.CrossSection.*;

public final class TollStation {
    public record Direction(int a,int b,int etc,int manual){
        public Direction{
            if(a<1||a>7||b<1||b>7||etc<0||manual<0||etc>7||manual>7||etc+manual<1||etc+manual>7)
                throw new IllegalArgumentException("每端每向车道和收费通道各为 1–7 条");
        }
        int units(){return etc+manual;}
    }
    public record Config(String name,boolean twoWay,boolean reverse,boolean left,boolean highway,Direction forward,
                         Direction backward,int charged,double lane,double passage,double height,boolean automatic){
        public Config(String name,boolean twoWay,boolean reverse,boolean left,boolean highway,Direction forward,
                      Direction backward,int charged,double lane,double passage,double height){
            this(name,twoWay,reverse,left,highway,forward,backward,charged,lane,passage,height,false);
        }
        public static final Config DEFAULT=new Config("",false,false,false,false,new Direction(2,2,1,2),new Direction(2,2,1,2),1,4,5,6);
        public Config{
            name=Objects.requireNonNull(name).strip();Objects.requireNonNull(forward);Objects.requireNonNull(backward);
            if(name.codePointCount(0,name.length())>40||name.codePoints().anyMatch(c->Character.isISOControl(c)||c==167))
                throw new IllegalArgumentException("站名最多 40 个字符，不能含控制符");
            if(!(lane>=2&&lane<=5&&passage>=4&&passage<=7&&height>=6&&height<=10)||charged<1||charged>(twoWay?3:1))
                throw new IllegalArgumentException("接口车道宽 2–5 m，通道净宽 4–7 m，净高 6–10 m");
        }
        public Config withName(String value){return new Config(value,twoWay,reverse,left,highway,forward,backward,charged,lane,passage,height,automatic);}
        boolean active(int direction){return (charged&(1<<direction))!=0;}
        List<Integer> order(){return !twoWay?List.of(0):left?List.of(0,1):List.of(1,0);}
        Direction side(int d){return d==0?forward:backward;}
        boolean reversed(int d){return twoWay?d==1:reverse;}
        public CrossSection section(Zone zone){
            var bands=new ArrayList<Band>();bands.add(band("left_edge",Kind.SHOULDER,Flow.NONE,.5));
            for(int d:order()){
                if(bands.size()>1)bands.add(new Band("median",Kind.BARRIER,Flow.NONE,1.2,0,"minecraft:smooth_stone"));
                var lanes=side(d);int count=switch(zone){case A->lanes.a();case B->lanes.b();case CORE->lanes.units();};
                boolean charge=zone==Zone.CORE&&active(d);var flow=reversed(d)?Flow.REVERSE:Flow.FORWARD;
                if(charge)bands.add(band("island_"+d+"_0",Kind.MEDIAN,Flow.NONE,1.2));
                for(int i=0;i<count;i++){
                    bands.add(band("lane_"+d+"_"+i,Kind.MOTOR,flow,charge?passage:lane));
                    if(charge)bands.add(band("island_"+d+"_"+(i+1),Kind.MEDIAN,Flow.NONE,1.2));
                }
            }
            bands.add(band("right_edge",Kind.SHOULDER,Flow.NONE,.5));
            return new CrossSection("toll_"+zone.name().toLowerCase(Locale.ROOT),1,bands,false,Map.of(),highway?RoadClass.HIGHWAY:RoadClass.ORDINARY);
        }
        private static Band band(String id,Kind kind,Flow flow,double width){return new Band(id,kind,flow,width,0,"splineroads:road/asphalt");}
    }
    public enum Zone { A, CORE, B }
    public record Piece(Config config,Zone zone,double from,double to,boolean inline,double approachA,List<RoadCurve> axis){
        public Piece(Config config,Zone zone,double from,double to,boolean inline,double approachA){this(config,zone,from,to,inline,approachA,List.of());}
        public Piece(Config config,Zone zone,double from,double to,boolean inline){this(config,zone,from,to,inline,0);}
        public Piece(Config config,Zone zone,double from,double to){this(config,zone,from,to,false);}
        public Piece{
            Objects.requireNonNull(config);Objects.requireNonNull(zone);
            axis=List.copyOf(axis);
            if(axis.size()>1024)throw new IllegalArgumentException("收费站连续曲线超出采样预算");
            if(!Double.isFinite(approachA)||approachA<0)throw new IllegalArgumentException("进站段长度无效");
            if(!(from>=0&&from<to&&to<=1))throw new IllegalArgumentException("站区里程范围无效");
        }
        public Piece within(double a,double b){return new Piece(config,zone,from+(to-from)*a,Math.min(1,from+(to-from)*b),inline,approachA,axis);}
        /** Composite zone curves are relative to this fragment's start. Work cuts retain
         * the complete zone and clip it by distance, without extrapolating one cubic
         * across a different authored curve. */
        public Piece within(double a,double b,double distanceA,double distanceB,Point3 offset){
            if(axis.isEmpty())return within(a,b);
            return new Piece(config,zone,from+(to-from)*distanceA,Math.min(1,from+(to-from)*distanceB),inline,approachA,
                    axis.stream().map(c->shift(c,offset.mul(-1))).toList());
        }
        private static RoadCurve shift(RoadCurve c,Point3 delta){return new RoadCurve(c.start().add(delta),c.out().add(delta),c.in().add(delta),c.end().add(delta));}
        public RoadRibbon wholePath(RoadCurve sub){
            return axis.isEmpty()?RoadRibbon.of(wholeCurve(sub)):
                    CircularRoute.ribbon(axis.stream().map(c->shift(c,sub.start())).toList());
        }
        RoadCurve wholeCurve(RoadCurve sub){
            if(from==0&&to==1)return sub;
            double span=to-from,first=-from/span,last=(1-from)/span;
            var a=sub.at(first);var b=sub.at(last);var da=sub.tangent(first);var db=sub.tangent(last);
            return new RoadCurve(a,RoadFixtures.offset(a,da.x()/span/3,da.y()/span/3,da.z()/span/3),
                RoadFixtures.offset(b,-db.x()/span/3,-db.y()/span/3,-db.z()/span/3),b);
        }
        record Range(double begin,double end,double total){}
        Range range(RoadCurve sub,double localLength){
            if(!axis.isEmpty()){double total=wholePath(sub).length();return new Range(from*total,to*total,total);}
            var full=wholeCurve(sub);
            if(!inline){
                double run=Math.hypot(full.end().x()-full.start().x(),full.end().z()-full.start().z());
                return new Range(from*run,to*run,run);
            }
            if(from==0&&to==1)return new Range(0,localLength,localLength);
            var axis=RoadRibbon.of(full);
            return new Range(from==0?0:Gantries.project(axis,sub.start()),to==1?axis.length():Gantries.project(axis,sub.end()),axis.length());
        }
        public RoadRibbon ribbon(RoadRibbon path,CrossSection profile,RoadCurve sub){
            double profileWidth=profile.width();
            if(zone==Zone.CORE)return path;
            var margins=inline?InlineStation.margins(profile):null;
            var coreProfile=inline?InlineStation.coreProfile(profile,config,margins):config.section(Zone.CORE);
            double port=profileWidth,core=coreProfile.width();
            var lateral=TollLateral.transition(profile,coreProfile);
            var distance=range(sub,path.length());
            int steps=Math.max(1,(int)Math.ceil(path.length()/3));var stations=new TreeSet<Double>();
            for(var s:path.stations())stations.add(s.length());
            for(int i=1;i<steps;i++)stations.add(path.length()*i/steps);
            var result=new ArrayList<RoadRibbon.Station>();
            for(double at:stations){
                double f=(distance.begin()+(distance.end()-distance.begin())*at/path.length())/distance.total();if(zone==Zone.B)f=1-f;
                double blend=f*f*f*(10+f*(-15+6*f));var s=path.station(at);
                double extra=(core-port)*blend;
                var widening=TollLateral.at(lateral,blend,port,extra);
                result.add(new RoadRibbon.Station(s.center(),s.rightX(),s.rightZ(),at,(port+extra)/port,widening));
            }
            return new RoadRibbon(result);
        }
    }
    /** Stable centre of the complete core even when this record is a construction slice. */
    public static RoadRibbon.Station coreCenter(RoadGraph.Segment part){
        var piece=part.edge().toll();
        if(piece==null||piece.zone()!=Zone.CORE)return null;
        var axis=piece.wholePath(part.curve());
        return axis.station(axis.length()/2);
    }
    public static double transition(Config c,Zone zone,double dy){
        var core=c.section(Zone.CORE);var port=c.section(zone);
        double delta=Math.abs(core.width()-port.width())/2;
        int changes=0;
        for(int d:c.order()){
            var side=c.side(d);int lanes=zone==Zone.A?side.a():side.b();
            changes=Math.max(changes,Math.abs(lanes-side.units()));
            double approach=lanes*c.lane(),wide=side.units()*(c.active(d)?c.passage()+1.2:c.lane())+(c.active(d)?1.2:0);
            delta=Math.max(delta,Math.abs(wide-approach)/(c.twoWay()?1:2));
        }
        return Math.max(Math.max(18,Math.max(1.875*delta/.22,Math.sqrt(5.78*delta*24)))+3*changes,1.5*Math.abs(dy)/.12+4);
    }
    public static List<RoadGraph.Segment> plan(RoadGraph.Segment axis,Config c){
        var start=axis.start();var end=axis.end();var a=start.position();var b=end.position();var edge=axis.edge();
        if(edge.structure().excavated())throw new IllegalArgumentException("收费站可选地面、自动或高架");
        double length=Math.hypot(b.x()-a.x(),b.z()-a.z()),dy=(b.y()-a.y())/2;
        double first=transition(c,Zone.A,dy),last=transition(c,Zone.B,dy),extra=length-first-last-28;
        if(length>2048||extra<-.00001)throw new IllegalArgumentException(String.format(Locale.ROOT,"站区水平长度 %.1f m，最少 %.1f m，最长 2048 m",length,first+28+last));
        double coreAt=first+extra/2;double middle=a.y()+dy;
        var nodes=new ArrayList<>(List.of(start));
        for(double distance:new double[]{coreAt,coreAt+28}){
            var p=a.mix(b,distance/length);nodes.add(new RoadGraph.Node(UUID.randomUUID(),new Point3(p.x(),middle,p.z())));
        }
        nodes.add(end);var roads=new ArrayList<RoadGraph.Segment>();
        for(var zone:Zone.values()){
            int i=zone.ordinal();var n=nodes.get(i);var m=nodes.get(i+1);
            var line=RoadCurve.line(n.position(),m.position());
            var out=new Point3(line.out().x(),n.position().y(),line.out().z());
            var in=new Point3(line.in().x(),m.position().y(),line.in().z());
            var road=new RoadGraph.Edge(UUID.randomUUID(),edge.owner(),n.id(),m.id(),out,in,c.section(zone),edge.clearance(),edge.structure(),
                RoadGraph.RailPath.NONE,edge.leftBoundary(),edge.rightBoundary(),edge.terrainWork()).withAlignment(edge.alignment()).withToll(new Piece(c,zone,0,1,false,coreAt)).withRampOptions(edge.rampOptions()).withFreeRamp(edge.freeRamp());
            roads.add(new RoadGraph.Segment(n,m,road));
        }
        return List.copyOf(roads);
    }
    /** Refit the equipment inside an existing station, preserving the curve, graph ports, and attached fixtures. */
    public static List<RoadGraph.Segment> refit(List<RoadGraph.Segment> group,Config config,java.util.function.Predicate<UUID> joined){
        var port=group.stream().filter(s->s.edge().toll().zone()==Zone.A).findFirst().orElseThrow(()->new IllegalArgumentException("收费站缺少 A 接口"));
        var saved=port.edge().toll();var previous=saved.config();
        var margins=saved.inline()?InlineStation.margins(port.edge().profile()):null;
        var core=saved.inline()?InlineStation.coreProfile(port.edge().profile(),config,margins):config.section(Zone.CORE);
        for(var zone:List.of(Zone.A,Zone.B)){
            var pieces=group.stream().filter(s->s.edge().toll().zone()==zone).toList();
            var outer=pieces.stream().filter(s->zone==Zone.A?s.edge().toll().from()==0:s.edge().toll().to()==1).findFirst()
                .orElseThrow(()->new IllegalArgumentException("收费站记录缺少外侧接口"));
            var node=zone==Zone.A?outer.start():outer.end();
            if((saved.inline()||joined.test(node.id()))&&(!config.section(zone).equals(previous.section(zone))||config.left()!=previous.left()))
                throw new IllegalArgumentException("已接道路的接口必须保留原有断面和车道方向");
            double available=pieces.stream().mapToDouble(s->s.ribbon().length()).sum();
            double width=(saved.inline()?port.edge().profile():config.section(zone)).width();
            double displacement=Math.abs(core.width()-width)/2;
            double required=Math.max(transition(config,zone,0),Math.max(1.875*displacement/.22,Math.sqrt(5.78*displacement*24)));
            // Renaming, changing lane charge type, and changing roof height do not enlarge the road.
            if(!config.section(Zone.CORE).equals(previous.section(Zone.CORE))&&available+.02<required)
                throw new IllegalArgumentException(String.format(Locale.ROOT,"%s 端已有 %.1f m 过渡，所选通道数需要 %.1f m",zone,available,required));
        }
        var result=new ArrayList<RoadGraph.Segment>();
        for(var s:group){
            var e=s.edge();var piece=e.toll();var zone=piece.zone();
            var section=zone==Zone.CORE?core:piece.inline()?e.profile():config.section(zone);
            if(section.bands().equals(e.profile().bands())&&section.roadClass()==e.profile().roadClass())section=e.profile();
            boolean shapeChanged=!section.equals(e.profile())||!previous.section(Zone.CORE).equals(config.section(Zone.CORE));
            var after=new RoadGraph.Edge(e.id(),e.owner(),e.start(),e.end(),e.out(),e.in(),section,e.clearance(),e.structure(),e.rail(),
                e.leftBoundary(),e.rightBoundary(),e.terrainWork(),e.startPort(),e.endPort(),e.paintPhase(),e.gantries(),
                shapeChanged?BridgePiers.Layout.UNPLANNED:e.supports(),e.excavation(),e.tapers(),e.alignment(),
                new Piece(config,zone,piece.from(),piece.to(),piece.inline(),piece.approachA(),piece.axis())).withRampOptions(e.rampOptions()).withFreeRamp(e.freeRamp());
            var changed=new RoadGraph.Segment(s.start(),s.end(),after);
            if(piece.inline()&&zone==Zone.CORE)InlineStation.checkBypasses(changed);
            result.add(changed);
        }
        return List.copyOf(result);
    }
    private TollStation(){}
}

