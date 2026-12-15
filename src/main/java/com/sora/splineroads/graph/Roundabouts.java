package com.sora.splineroads.graph;

import java.util.*;

/** Eight editable circular arcs with SR 2.2's eight entry points. North is negative Z. */
public final class Roundabouts {
    public static List<RoadGraph.Segment> create(UUID owner,Point3 center,double radius,int lanes,boolean leftTraffic,boolean outerRail,RoadGraph.Structure structure,double clearance){
        if(!Double.isFinite(radius)||radius<10||radius>48||lanes<1||lanes>2)throw new IllegalArgumentException("环岛中心线半径须为 10–48 米，支持单、双车道");
        return assemble(owner,UUID.randomUUID(),center,radius,lanes,4,leftTraffic,outerRail,structure,clearance);
    }
    public static List<RoadGraph.Segment> fromLegacy(UUID owner,UUID assembly,Point3 center,double island,int lanes,double width,boolean leftTraffic,boolean outerRail){
        if(!Double.isFinite(island)||!Double.isFinite(width)||island<6||island>48||lanes<1||lanes>3||width<2||width>6)
            throw new IllegalArgumentException("旧环岛尺寸超出 SR 2.2 的范围");
        return assemble(owner,assembly,center,island+lanes*width/2,lanes,width,leftTraffic,outerRail,RoadGraph.Structure.GROUND,5);
    }
    private static UUID part(UUID group,String key,int index){
        return UUID.nameUUIDFromBytes((group+"/"+key+"/"+index).getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
    private static List<RoadGraph.Segment> assemble(UUID owner,UUID alignment,Point3 center,double radius,int lanes,double width,boolean leftTraffic,boolean outerRail,RoadGraph.Structure structure,double clearance){
        int sign=leftTraffic?1:-1;var nodes=new ArrayList<RoadGraph.Node>();
        var bands=new ArrayList<CrossSection.Band>();
        for(int i=0;i<lanes;i++)bands.add(StandardSections.band("ring_lane_"+i,CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,width));
        var profile=new CrossSection("roundabout_"+(leftTraffic?"left":"right")+(outerRail?"_rail":""),1,bands,false,Map.of(),CrossSection.RoadClass.ORDINARY);
        double step=sign*Math.PI/4,handle=radius*4*Math.tan(Math.PI/16)/3;
        for(int i=0;i<8;i++){
            double angle=-Math.PI/2+i*step;
            nodes.add(new RoadGraph.Node(part(alignment,"node",i),new Point3(center.x()+radius*Math.cos(angle),center.y(),center.z()+radius*Math.sin(angle)),Map.of(),null,TrafficSignals.NONE,true));
        }
        var parts=new ArrayList<RoadGraph.Segment>();
        for(int i=0;i<8;i++){
            var a=nodes.get(i);var b=nodes.get((i+1)%8);double t=-Math.PI/2+i*step;
            var out=RoadFixtures.offset(a.position(),-sign*Math.sin(t)*handle,0,sign*Math.cos(t)*handle);
            var in=RoadFixtures.offset(b.position(),sign*Math.sin(t+step)*handle,0,-sign*Math.cos(t+step)*handle);
            var e=new RoadGraph.Edge(part(alignment,"edge",i),owner,a.id(),b.id(),out,in,profile,clearance,structure).withAlignment(alignment).withPaintPhase(i*Math.abs(step)*radius);
            parts.add(new RoadGraph.Segment(a,b,e));
        }
        return List.copyOf(parts);
    }
    /** Resize an authored ring around its original center without changing road, node or port identities. */
    public static Point3 center(List<RoadGraph.Segment> roads){
        if(roads.size()<8||roads.stream().anyMatch(s->!ring(s.edge().profile())))
            throw new IllegalArgumentException("请选择完整的环道");
        var next=new HashMap<UUID,UUID>();
        var xs=new DoubleSummaryStatistics();var zs=new DoubleSummaryStatistics();
        for(var road:roads){
            if(next.put(road.start().id(),road.end().id())!=null)throw new IllegalArgumentException("环道存在岔路");
            var point=road.start().position();xs.accept(point.x());zs.accept(point.z());
        }
        var first=roads.get(0).start();var cursor=first.id();
        do{cursor=next.remove(cursor);}while(cursor!=null&&!cursor.equals(first.id()));
        if(cursor==null||!next.isEmpty())throw new IllegalArgumentException("请选择完整的闭合环道");
        // The four cardinal ports survive road splits; split nodes must not bias the center.
        return new Point3((xs.getMin()+xs.getMax())*.5,first.position().y(),(zs.getMin()+zs.getMax())*.5);
    }
    public static List<RoadGraph.Segment> refit(List<RoadGraph.Segment> before,double radius,int lanes,boolean rail){
        var center=center(before);double oldRadius=radius(before,center);
        if(oldRadius<1)throw new IllegalArgumentException("无法确定环岛半径");
        var first=before.get(0).edge();
        var profile=create(first.owner(),center,radius,lanes,left(first.profile()),rail,first.structure(),first.clearance()).get(0).edge().profile();
        double factor=radius/oldRadius;var result=new ArrayList<RoadGraph.Segment>();
        for(var road:before){
            var e=road.edge();
            if(!e.alignment().equals(first.alignment()))throw new IllegalArgumentException("请选择同一环岛的路段");
            var a=ringNode(road.start(),center,factor);var b=ringNode(road.end(),center,factor);
            var out=scalePlan(e.out(),center,factor);var in=scalePlan(e.in(),center,factor);
            var bands=profile.bands().stream().map(band->e.profile().bands().stream().filter(old->old.id().equals(band.id())).findFirst().orElse(band)).toList();
            var nextProfile=new CrossSection(profile.id(),e.profile().version(),bands,e.profile().dashedCenter(),e.profile().markings(),profile.roadClass(),e.profile().medianConversion(),e.profile().lighting(),e.profile().bridge(),e.profile().speedLimit());
            var fixtures=e.gantries().stream().map(g->g.translate(scalePlan(g.anchor(),center,factor).sub(g.anchor()),false)).toList();
            var edge=new RoadGraph.Edge(e.id(),e.owner(),a.id(),b.id(),out,in,nextProfile,
                    e.clearance(),e.structure(),e.rail(),e.leftBoundary(),e.rightBoundary(),e.terrainWork(),e.startPort(),e.endPort(),e.paintPhase()*factor,fixtures).withAlignment(e.alignment()).withRampOptions(e.rampOptions()).withFreeRamp(e.freeRamp());
            if(!e.tapers().isEmpty()){
                var laneIds=bands.stream().map(CrossSection.Band::id).toList();
                var oldPath=road.ribbon();var newPath=RoadRibbon.of(new RoadCurve(a.position(),out,in,b.position()),a.curveCut(),b.curveCut());
                var tapers=new ArrayList<LaneTapers.Span>();
                for(var span:e.tapers()){
                    if(!laneIds.contains(span.lane())||!LaneTapers.CLOSED_EDGE.equals(span.receiver())&&!LaneTapers.SHOULDER_EDGE.equals(span.receiver())&&!laneIds.contains(span.receiver()))throw new IllegalArgumentException("减少车道会删除现有合流的起点或接收车道，请先移除该合流");
                    double from=Gantries.project(newPath,scalePlan(oldPath.station(span.from()).center(),center,factor));
                    double to=Gantries.project(newPath,scalePlan(oldPath.station(span.to()).center(),center,factor));
                    tapers.add(new LaneTapers.Span(span.id(),span.lane(),span.receiver(),from,to,span.begin(),span.end(),span.closedAt(),span.reopenAt(),span.painted(),span.outerBegin(),span.outerEnd()));
                }
                edge=edge.withTapers(tapers);
            }
            result.add(new RoadGraph.Segment(a,b,edge));
        }
        return List.copyOf(result);
    }
    public static double radius(List<RoadGraph.Segment> roads,Point3 center){
        return roads.stream().mapToDouble(s->s.start().position().x()-center.x()).max().orElseThrow();
    }
    private static Point3 scalePlan(Point3 p,Point3 center,double factor){
        return new Point3(center.x()+(p.x()-center.x())*factor,p.y(),center.z()+(p.z()-center.z())*factor);
    }
    private static RoadGraph.Node ringNode(RoadGraph.Node n,Point3 center,double factor){
        return new RoadGraph.Node(n.id(),scalePlan(n.position(),center,factor),n.rules(),n.socket(),n.signals(),n.curveCut(),n.oneSide(),n.mainPort(),n.furniture());
    }
    public static boolean ring(CrossSection profile){return profile.id().startsWith("roundabout_")&&profile.bands().stream().allMatch(b->b.id().startsWith("ring_lane_"));}
    public static boolean left(CrossSection profile){return profile.id().startsWith("roundabout_left");}
    public static void island(List<RoadFixtures.Part> parts,RoadGraph.Segment road,RoadRibbon path){
        var profile=road.edge().profile();if(!ring(profile))return;
        var a=road.start().position();var b=road.end().position();
        var ta=road.curve().tangent(0);var tb=road.curve().tangent(1);
        double ax=-ta.z(),az=ta.x(),bx=-tb.z(),bz=tb.x(),det=ax*bz-az*bx;
        if(Math.abs(det)<1e-8)return;
        double k=((b.x()-a.x())*bz-(b.z()-a.z())*bx)/det;
        var center=new Point3(a.x()+ax*k,a.y(),a.z()+az*k);
        if(center.distance(a)>48.5||Math.abs(center.distance(a)-center.distance(b))>.3)return;
        double inner=(left(profile)?1:-1)*profile.width()/2;
        var stations=path.stations();var zero=new Point3(0,0,0);
        for(int i=1;i<stations.size();i++){
            var start=stations.get(i-1);var end=stations.get(i);
            double sign=left(profile)?1:-1,curb=Streetscape.CURB_WIDTH;
            var outerA=start.at(inner);var outerB=end.at(inner);
            var p=start.at(inner+sign*curb);var q=end.at(inner+sign*curb);
            double width=p.distance(q);if(width<1e-6)continue;
            // Both faces of the rim share the island's actual station vertices, including arc seams.
            parts.add(new RoadFixtures.Part(outerA.mix(p,.5),outerB.mix(q,.5),curb,Streetscape.CURB_HEIGHT,
                    Streetscape.CURB_COLOR,true,true,p.sub(outerA).mul(sign/curb),q.sub(outerB).mul(sign/curb),
                    RoadFixtures.Surface.CONCRETE));
            var mid=p.mix(q,.5);var frame=p.sub(q).mul(sign/width);
            parts.add(new RoadFixtures.Part(mid,center,width,Streetscape.CURB_HEIGHT,0xffcab5a0,true,true,frame,zero,RoadFixtures.Surface.SOIL));
            var rise=new Point3(0,Streetscape.CURB_HEIGHT,0);
            parts.add(new RoadFixtures.Part(mid.add(rise),center.add(rise),width,.4,0xff80ab57,true,true,frame,zero,RoadFixtures.Surface.LEAVES));
        }
    }
    private Roundabouts(){}
}
