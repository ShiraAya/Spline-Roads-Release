package com.sora.splineroads.graph;

import java.util.*;

/** Give a fitted collector its own paved band without stretching the surveyed
 * motor, planting, bicycle or walking bands. The extra width disappears again
 * before the existing road resumes. */
public final class InterchangeWeaving {
    private static final String LEFT="sr_weaving_aux_left",RIGHT="sr_weaving_aux_right";
    private static final double FADE=48,END_RESERVE=24;
    private record Collector(RampMouths.Alignment run,RampMouths.Alignment host,int side,double from,double to,double width){}
    public static boolean auxiliary(CrossSection.Band band){return band.id().equals(LEFT)||band.id().equals(RIGHT);}
    private static boolean slow(RoadGraph.Segment road){
        return !road.edge().laneConnector()&&road.edge().profile().roadClass()==CrossSection.RoadClass.ORDINARY
                &&road.edge().profile().bands().stream().anyMatch(b->b.kind()==CrossSection.Kind.CYCLE||b.kind()==CrossSection.Kind.WALK);
    }
    public static InterchangeLayout.Plan prepare(InterchangeLayout.Plan source){
        if(source.roads().stream().noneMatch(InterchangeWeaving::slow)
                ||source.roads().stream().noneMatch(r->InterchangeLayout.weavingSide(r.edge().profile())!=0))return source;
        var geometry=RampMouths.layout(source.roads());var collectors=new ArrayList<Collector>();
        for(var run:geometry.alignments()){
            if(InterchangeLayout.weavingSide(run.profile())==0)continue;
            var middle=run.path().station(run.path().length()/2);
            var host=geometry.alignments().stream().filter(a->slow(a.pieces().get(0)))
                    .filter(a->{var at=RampMouths.project(a.path(),middle.center()).station();return Math.abs(at.center().y()-middle.center().y())<.1
                            &&Math.abs(RampMouths.dot(RampMouths.tangent(at),RampMouths.tangent(middle)))>.94;})
                    .min(Comparator.comparingDouble(a->RampMouths.project(a.path(),middle.center()).distance())).orElse(null);
            if(host==null||host.profile().bands().stream().anyMatch(InterchangeWeaving::auxiliary))continue;
            int side=RampMouths.project(host.path(),middle.center()).lateral()<0?-1:1;
            double a=Gantries.project(host.path(),run.path().station(0).center()),b=Gantries.project(host.path(),run.path().station(run.path().length()).center());
            double width=run.path().stations().stream().mapToDouble(r->r.widthScale()*run.profile().width()).max().orElseThrow();
            collectors.add(new Collector(run,host,side,Math.min(a,b)-END_RESERVE,Math.max(a,b)+END_RESERVE,width));
        }
        if(collectors.isEmpty())return source;
        var collectorById=new HashMap<UUID,Collector>();var moves=new HashMap<UUID,Point3>();
        for(var collector:collectors)for(var road:collector.run().pieces()){
            collectorById.put(road.edge().id(),collector);
            var path=road.ribbon();
            for(var node:List.of(road.start(),road.end())){
                var row=path.station(node==road.start()?0:path.length());
                moves.put(node.id(),collectorPoint(collector,row.center(),row.widthScale()*road.edge().profile().width()).sub(node.position()));
            }
        }
        var nodes=new HashMap<UUID,RoadGraph.Node>();var result=new ArrayList<RoadGraph.Segment>();
        for(var road:source.roads()){
            var e=road.edge();var piece=e.interchange();var collector=collectorById.get(e.id());
            var hostCollectors=collectors.stream().filter(c->c.host().pieces().stream().anyMatch(p->p.edge().id().equals(road.edge().id()))).toList();
            var profile=e.profile();var tapers=new ArrayList<>(e.tapers());
            double widthRatio=1;
            if(!hostCollectors.isEmpty()){
                double width=hostCollectors.stream().mapToDouble(Collector::width).max().orElseThrow();
                profile=withAuxiliary(profile,width);widthRatio=profile.width()/e.profile().width();
                var host=hostCollectors.get(0).host();double offset=host.offsets().get(host.pieces().indexOf(road));
                for(int side:new int[]{-1,1}){
                    String lane=side<0?LEFT:RIGHT;var onSide=hostCollectors.stream().filter(c->c.side()==side).toList();
                    if(onSide.isEmpty())tapers.add(new LaneTapers.Span(UUID.randomUUID(),lane,LaneTapers.SHOULDER_EDGE,0,road.ribbon().length(),0,1,1,1,false,1,1));
                    else{
                        double from=onSide.stream().mapToDouble(Collector::from).min().orElseThrow(),to=onSide.stream().mapToDouble(Collector::to).max().orElseThrow();
                        var spans=List.of(new LaneTapers.Span(UUID.randomUUID(),lane,LaneTapers.SHOULDER_EDGE,Math.max(0,from-FADE),Math.max(.01,from),0,1,1,1,false,1,0),
                                new LaneTapers.Span(UUID.randomUUID(),lane,LaneTapers.SHOULDER_EDGE,Math.min(host.path().length()-.01,to),Math.min(host.path().length(),to+FADE),0,1,1,1,false,0,1));
                        tapers.addAll(LaneTapers.within(spans,offset,offset+road.ribbon().length()));
                    }
                }
            }
            var firstMove=moves.getOrDefault(road.start().id(),new Point3(0,0,0));
            var lastMove=moves.getOrDefault(road.end().id(),new Point3(0,0,0));
            if(piece!=null&&(collector!=null||!hostCollectors.isEmpty()||firstMove.distance(new Point3(0,0,0))>1e-9||lastMove.distance(new Point3(0,0,0))>1e-9)){
                var path=piece.ribbon(road.start().position(),road.end().position(),e.profile().width());var knots=new ArrayList<InterchangeLayout.Knot>();
                for(int i=0;i<piece.knots().size();i++){
                    var knot=piece.knots().get(i);var row=path.stations().get(i);var point=knot.point();
                    if(collector!=null)point=collectorPoint(collector,point,knot.width());
                    else if(e.laneConnector())point=point.add(firstMove.mul(endWeight(row.length()))).add(lastMove.mul(endWeight(path.length()-row.length())));
                    knots.add(new InterchangeLayout.Knot(point,knot.width()*widthRatio));
                }
                piece=new InterchangeLayout.Piece(piece.group(),piece.style(),piece.order(),piece.name(),knots,piece.reference(),piece.terminalFlags());
            }
            var first=piece==null?road.start().position():piece.knots().get(0).point();var last=piece==null?road.end().position():piece.knots().get(piece.knots().size()-1).point();
            var a=nodes.computeIfAbsent(road.start().id(),id->road.start().moved(first));var b=nodes.computeIfAbsent(road.end().id(),id->road.end().moved(last));
            e=e.withProfile(profile).withInterchange(piece).withTapers(tapers);
            result.add(new RoadGraph.Segment(a,b,e));
        }
        return new InterchangeLayout.Plan(List.copyOf(result),source.ports().stream().map(p->nodes.getOrDefault(p.id(),p)).toList());
    }
    private static double endWeight(double distance){double t=Math.max(0,Math.min(1,1-Math.max(0,distance-8)/32));return t*t*(3-2*t);}
    private static Point3 collectorPoint(Collector collector,Point3 point,double width){
        var host=collector.host();var at=RampMouths.project(host.path(),point).station();var profile=host.profileAt(at.length());
        int side=collector.side();
        double edge=side*Math.max(side*RampMouths.motorPaintEdge(profile,side),side*RampMouths.motorEdge(profile,side)+.2);
        var boundary=at.at(edge);
        double scale=Math.hypot(at.rightX(),at.rightZ());
        return new Point3(boundary.x()+collector.side()*at.rightX()/scale*(width/2-.2),point.y(),boundary.z()+collector.side()*at.rightZ()/scale*(width/2-.2));
    }
    private static CrossSection withAuxiliary(CrossSection original,double width){
        var bands=original.bands();int first=-1,last=-1;
        for(int i=0;i<bands.size();i++)if(bands.get(i).kind()==CrossSection.Kind.MOTOR||bands.get(i).kind()==CrossSection.Kind.BUS){if(first<0)first=i;last=i;}
        int left=first,right=last+1;
        while(left>0&&bands.get(left-1).kind()==CrossSection.Kind.SHOULDER)left--;
        while(right<bands.size()&&bands.get(right).kind()==CrossSection.Kind.SHOULDER)right++;
        var result=new ArrayList<CrossSection.Band>();
        for(int i=0;i<=bands.size();i++){
            if(i==left)result.add(new CrossSection.Band(LEFT,CrossSection.Kind.SHOULDER,CrossSection.Flow.NONE,width,bands.get(first).height(),"splineroads:road/asphalt"));
            if(i==right)result.add(new CrossSection.Band(RIGHT,CrossSection.Kind.SHOULDER,CrossSection.Flow.NONE,width,bands.get(last).height(),"splineroads:road/asphalt"));
            if(i<bands.size())result.add(bands.get(i));
        }
        return new CrossSection(original.id(),original.version(),result,original.dashedCenter(),original.markings(),original.roadClass(),original.medianConversion(),original.lighting(),original.bridge(),original.speedLimit(),original.roadName());
    }
    private InterchangeWeaving(){}
}
