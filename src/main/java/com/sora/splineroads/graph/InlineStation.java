package com.sora.splineroads.graph;

import java.util.*;
import static com.sora.splineroads.graph.CrossSection.*;

/** Inserts a station in an existing cubic alignment, keeping the two exterior fragments and their ports. */
public final class InlineStation {
    /** A continuous usable portion of one road. Junctions and section changes end it. */
    public record Corridor(List<RoadGraph.Segment> roads,double selectedOffset,double length){
        public Corridor(List<RoadGraph.Segment> roads,double selectedOffset){this(roads,selectedOffset,roads.stream().mapToDouble(r->r.ribbon().length()).sum());}
        public Corridor{roads=List.copyOf(roads);if(roads.isEmpty())throw new IllegalArgumentException("请选择既有道路");}
        public RoadRibbon ribbon(){return roads.size()==1?roads.get(0).ribbon():CircularRoute.ribbon(roads.stream().map(RoadGraph.Segment::curve).toList());}
        public boolean contains(UUID id){return roads.stream().anyMatch(r->r.edge().id().equals(id));}
    }
    public record Placement(List<RoadGraph.Segment> before,List<RoadGraph.Segment> after){}
    public record Limits(double first,double last,double span){
        public boolean available(){return last>=first;}
        public double nearest(double meter){if(!available())throw new IllegalArgumentException("连续道路长度不足以容纳当前收费站");return Math.max(first,Math.min(last,meter));}
        public String explanation(){return available()?String.format(Locale.ROOT,"可用站中心 %.1f–%.1f m（沿连续道路）",first,last):
                String.format(Locale.ROOT,"当前连续道路不足 %.1f m；站区两侧各需 %.1f m，站外各留 2 m",2*span+4,span);}
    }
    public static Corridor corridor(Collection<RoadGraph.Segment> all,UUID selected){
        return corridor(all,selected,null);
    }
    public static Corridor corridor(Collection<RoadGraph.Segment> all,UUID selected,java.util.function.ToIntFunction<UUID> degree){
        var byId=new HashMap<UUID,RoadGraph.Segment>();var incident=new HashMap<UUID,List<RoadGraph.Segment>>();
        for(var road:all){byId.put(road.edge().id(),road);incident.computeIfAbsent(road.start().id(),k->new ArrayList<>()).add(road);incident.computeIfAbsent(road.end().id(),k->new ArrayList<>()).add(road);}
        var seed=byId.get(selected);if(seed==null)throw new IllegalArgumentException("所选道路已变化，请重新选择");defaults(seed);
        var ordered=new LinkedList<RoadGraph.Segment>();ordered.add(seed);var seen=new HashSet<UUID>();seen.add(selected);
        for(boolean before:new boolean[]{true,false})while(ordered.size()<1024){
            var edge=before?ordered.getFirst():ordered.getLast();var node=before?edge.start():edge.end();
            var neighbors=incident.getOrDefault(node.id(),List.of());
            if(node.socket()!=null||neighbors.size()!=2||degree!=null&&degree.applyAsInt(node.id())!=2)break;
            var next=neighbors.stream().filter(r->!r.edge().id().equals(edge.edge().id())).findFirst().orElse(null);
            if(next==null||seen.contains(next.edge().id())||!compatible(seed,next))break;
            if(before?!next.end().id().equals(node.id()):!next.start().id().equals(node.id()))break;
            if(before?next.end().position().distance(edge.start().position())>.03:next.start().position().distance(edge.end().position())>.03)break;
            seen.add(next.edge().id());if(before)ordered.addFirst(next);else ordered.addLast(next);
        }
        double offset=0;for(var road:ordered){if(road.edge().id().equals(selected))break;offset+=road.ribbon().length();}
        return new Corridor(ordered,offset);
    }
    private static boolean compatible(RoadGraph.Segment a,RoadGraph.Segment b){
        var e=a.edge();var f=b.edge();var p=e.profile();var q=f.profile();
        return e.form()==null&&e.interchange()==null&&e.freeRamp()==null&&e.alignment().equals(f.alignment())&&f.toll()==null&&f.rail().sources().isEmpty()&&!f.structure().excavated()
                &&f.form()==null&&f.interchange()==null&&f.freeRamp()==null&&p.bands().equals(q.bands())&&p.roadClass()==q.roadClass();
    }
    public record Margins(List<Band> left,List<Band> right,double leftWidth,double rightWidth) {}
    private static boolean drive(Band b){return b.kind()==Kind.MOTOR||b.kind()==Kind.BUS;}
    static Margins margins(CrossSection profile){
        var bands=profile.bands();int first=0,last=bands.size()-1;
        while(first<bands.size()&&!drive(bands.get(first)))first++;
        while(last>=first&&!drive(bands.get(last)))last--;
        if(first>last)throw new IllegalArgumentException("所选道路没有机动车道");
        for(int i=first;i<=last;i++)if(bands.get(i).kind()==Kind.WALK||bands.get(i).kind()==Kind.CYCLE)
            throw new IllegalArgumentException("位于机动车道之间的慢行通道需要先接到道路外侧，避免平面横穿收费车道");
        var left=bands.subList(0,first);var right=bands.subList(last+1,bands.size());
        return new Margins(left,right,left.stream().mapToDouble(Band::width).sum(),right.stream().mapToDouble(Band::width).sum());
    }
    public static TollStation.Config defaults(RoadGraph.Segment road){
        var edge=road.edge();var profile=edge.profile();
        if(edge.toll()!=null||!edge.rail().sources().isEmpty()||profile.roadClass()==RoadClass.TURN_LANE)
            throw new IllegalArgumentException("请选择普通道路或高速主线路段");
        if(edge.structure().excavated())throw new IllegalArgumentException("请在地面或高架段设置收费站");
        margins(profile);
        var lanes=profile.bands().stream().filter(InlineStation::drive).toList();
        int f=(int)lanes.stream().filter(b->b.direction()==Flow.FORWARD).count();
        int r=(int)lanes.stream().filter(b->b.direction()==Flow.REVERSE).count();
        if(f+r!=lanes.size())throw new IllegalArgumentException("请先为机动车道设置通行方向");
        boolean both=f>0&&r>0,reverse=f==0;
        int a=reverse?r:f,b=Math.max(1,r);
        double nominal=lanes.stream().mapToDouble(Band::width).average().orElseThrow();
        var forward=new TollStation.Direction(a,a,0,a);var backward=new TollStation.Direction(b,b,0,b);
        return new TollStation.Config("",both,reverse,both&&lanes.get(0).direction()==Flow.FORWARD,
            profile.roadClass()==RoadClass.HIGHWAY,forward,backward,both?3:1,Math.max(2,Math.min(5,nominal)),4,6);
    }
    static CrossSection coreProfile(CrossSection original,TollStation.Config config,Margins margins){
        var center=config.section(TollStation.Zone.CORE);
        var result=new ArrayList<>(margins.left());var used=new HashSet<String>();
        margins.left().forEach(b->used.add(b.id()));margins.right().forEach(b->used.add(b.id()));
        for(var band:center.bands().subList(1,center.bands().size()-1)){
            if(used.contains(band.id()))throw new IllegalArgumentException("侧带标识与收费岛或收费车道重复："+band.id());
            if(band.id().equals("median")){
                var dividers=original.bands().stream().filter(b->!margins.left().contains(b)&&!margins.right().contains(b)&&!drive(b)).toList();
                if(!dividers.isEmpty()){result.addAll(dividers);continue;}
            }
            result.add(band);
        }
        result.addAll(margins.right());
        return new CrossSection(center.id(),1,result,false,Map.of(),original.roadClass(),original.medianConversion(),original.lighting(),original.bridge(),original.speedLimit());
    }
    public static Limits limits(Corridor corridor,TollStation.Config config){
        var road=corridor.roads().get(0);checkPorts(road,config);double span=span(road.edge().profile(),config);
        return new Limits(span+2,corridor.length()-span-2,span);
    }
    private static double span(CrossSection profile,TollStation.Config config){
        var core=coreProfile(profile,config,margins(profile));
        double displacement=Math.abs(core.width()-profile.width())/2;
        double approach=Math.max(TollStation.transition(config,TollStation.Zone.A,0),TollStation.transition(config,TollStation.Zone.B,0));
        int changes=Math.max(Math.abs(config.forward().units()-config.forward().a()),config.twoWay()?Math.abs(config.backward().units()-config.backward().a()):0);
        approach=Math.max(approach,Math.max(1.875*displacement/.22,Math.sqrt(5.78*displacement*24))+changes*3);
        return Math.ceil((approach+14)*2)/2;
    }
    private static void checkPorts(RoadGraph.Segment road,TollStation.Config config){
        var fixed=defaults(road);
        if(fixed.twoWay()!=config.twoWay()||fixed.reverse()!=config.reverse()||fixed.left()!=config.left()||
            fixed.highway()!=config.highway()||fixed.lane()!=config.lane()||!samePorts(fixed.forward(),config.forward())||!samePorts(fixed.backward(),config.backward()))
            throw new IllegalArgumentException("接口车道、方向和宽度由原道路确定");
    }
    /** Replace only the pieces touched by the station, retaining every original curve,
     * exterior node and port. A construction seam is not the end of the road. */
    public static Placement insert(Corridor corridor,double meter,TollStation.Config config){
        var limits=limits(corridor,config);
        if(!Double.isFinite(meter)||!limits.available()||meter<limits.first()||meter>limits.last())
            throw new IllegalArgumentException(limits.explanation());
        if(corridor.roads().size()==1){var road=corridor.roads().get(0);return new Placement(List.of(road),insert(road,meter,config));}
        double[] bounds={meter-limits.span(),meter-14,meter+14,meter+limits.span()};
        var before=new ArrayList<RoadGraph.Segment>();var raw=new ArrayList<RoadGraph.Segment>();var zones=new ArrayList<Integer>();
        var zoneParts=new ArrayList<List<RoadGraph.Segment>>();for(int i=0;i<3;i++)zoneParts.add(new ArrayList<>());
        double offset=0;
        for(var road:corridor.roads()){
            var path=road.ribbon();double length=path.length(),end=offset+length;
            if(end<=bounds[0]+1e-7||offset>=bounds[3]-1e-7){offset=end;continue;}
            checkPorts(road,config);checkFixtures(road,Math.max(0,bounds[0]-offset),Math.min(length,bounds[3]-offset));before.add(road);
            var cuts=new ArrayList<Double>();for(double at:bounds)if(at-offset>1e-6&&at-offset<length-1e-6)cuts.add(at-offset);
            var parts=cuts.isEmpty()?List.of(road):RoadJunctions.splitAtMeters(road,cuts.stream().mapToDouble(Double::doubleValue).toArray());
            double at=offset;
            for(var part:parts){double next=at+part.ribbon().length(),middle=(at+next)/2;int zone=-1;
                if(middle>bounds[0]&&middle<bounds[3])zone=middle<bounds[1]?0:middle<bounds[2]?1:2;
                raw.add(part);zones.add(zone);if(zone>=0)zoneParts.get(zone).add(part);at=next;
            }
            offset=end;
        }
        var after=new ArrayList<RoadGraph.Segment>();UUID stationId=UUID.randomUUID();double[] used=new double[3];
        for(int i=0;i<raw.size();i++){
            var part=raw.get(i);int index=zones.get(i);if(index<0){after.add(part);continue;}
            var pieces=zoneParts.get(index);var curves=pieces.stream().map(RoadGraph.Segment::curve).toList();
            double total=pieces.stream().mapToDouble(s->s.ribbon().length()).sum(),length=part.ribbon().length();
            double from=used[index]/total,to=part==pieces.get(pieces.size()-1)?1:Math.min(1,(used[index]+length)/total);used[index]+=length;
            var origin=part.start().position();var relative=curves.stream().map(c->new RoadCurve(c.start().sub(origin),c.out().sub(origin),c.in().sub(origin),c.end().sub(origin))).toList();
            var zone=TollStation.Zone.values()[index];var e=part.edge();var profile=e.profile();
            var section=zone==TollStation.Zone.CORE?coreProfile(profile,config,margins(profile)):profile;
            var next=new RoadGraph.Edge(e.id(),e.owner(),e.start(),e.end(),e.out(),e.in(),section,e.clearance(),e.structure(),e.rail(),
                e.leftBoundary(),e.rightBoundary(),e.terrainWork(),e.startPort(),e.endPort(),e.paintPhase(),List.of(),
                BridgePiers.Layout.UNPLANNED,RoadCut.Layout.NONE,List.of(),stationId)
                .withToll(new TollStation.Piece(config,zone,from,to,true,limits.span()-14,relative)).withRampOptions(e.rampOptions()).withFreeRamp(e.freeRamp());
            var changed=new RoadGraph.Segment(part.start(),part.end(),next);if(zone==TollStation.Zone.CORE)checkBypasses(changed);after.add(changed);
        }
        return new Placement(List.copyOf(before),List.copyOf(after));
    }
    private static void checkFixtures(RoadGraph.Segment road,double from,double to){
        var edge=road.edge();var path=road.ribbon();
        for(var g:edge.gantries()){double at=Gantries.project(path,g.anchor());if(at>=from&&at<=to)throw new IllegalArgumentException("站区内有手动龙门架，请移动架位或改选站中心");}
        for(var taper:edge.tapers())if(Math.max(taper.from(),taper.to())>from&&Math.min(taper.from(),taper.to())<to)
            throw new IllegalArgumentException("站区与既有车道渐变重叠，请改选站中心");
    }
    public static List<RoadGraph.Segment> insert(RoadGraph.Segment road,double meter,TollStation.Config config){
        checkPorts(road,config);
        var edge=road.edge();var profile=edge.profile();var margins=margins(profile);
        var core=coreProfile(profile,config,margins);var path=road.ribbon();
        double span=span(profile,config),from=meter-span,to=meter+span;
        if(!Double.isFinite(meter)||from<2||to>path.length()-2)
            throw new IllegalArgumentException(String.format(Locale.ROOT,"站中心两侧各需 %.1f m 站区，站外各留至少 2 m 原路",span));
        checkFixtures(road,from,to);
        var pieces=new ArrayList<>(RoadJunctions.splitAtMeters(road,from,meter-14,meter+14,to));
        UUID stationId=UUID.randomUUID();
        for(var zone:TollStation.Zone.values()){
            int i=zone.ordinal()+1;var s=pieces.get(i);var e=s.edge();
            var section=zone==TollStation.Zone.CORE?core:profile;
            var next=new RoadGraph.Edge(e.id(),e.owner(),e.start(),e.end(),e.out(),e.in(),section,e.clearance(),e.structure(),e.rail(),
                e.leftBoundary(),e.rightBoundary(),e.terrainWork(),e.startPort(),e.endPort(),e.paintPhase(),List.of(),
                BridgePiers.Layout.UNPLANNED,RoadCut.Layout.NONE,List.of(),stationId).withToll(new TollStation.Piece(config,zone,0,1,true,span-14)).withRampOptions(e.rampOptions()).withFreeRamp(e.freeRamp());
            pieces.set(i,new RoadGraph.Segment(s.start(),s.end(),next));
        }
        checkBypasses(pieces.get(2));
        return List.copyOf(pieces);
    }
    static void checkBypasses(RoadGraph.Segment core){
        var profile=core.edge().profile();
        if(profile.bands().stream().noneMatch(b->b.kind()==Kind.WALK||b.kind()==Kind.CYCLE))return;
        var path=core.ribbon();var fittings=TollFurniture.build(core,path).parts().stream()
            .filter(RoadFixtures.Part::solid).flatMap(p->p.collision().stream()).toList();
        double left=-profile.width()/2;
        for(var b:profile.bands()){
            double right=left+b.width();
            if(b.kind()==Kind.WALK||b.kind()==Kind.CYCLE){
                for(var deck:RoadEnvelope.strip(path,left,right,b.height(),core.edge().clearance())){
                    for(var fixed:fittings){
                        var issue=RoadEnvelope.check(deck,fixed);
                        if(issue!=null&&!ForceBuild.enabled())throw new IllegalArgumentException("收费设施侵入慢行通道，请移动站中心："+issue.message());
                    }
                }
            }
            left=right;
        }
    }
    private static boolean samePorts(TollStation.Direction a,TollStation.Direction b){return a.a()==b.a()&&a.b()==b.b();}
    private InlineStation(){}
}
