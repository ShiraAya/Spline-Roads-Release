package com.sora.splineroads.graph;

import java.util.*;
import java.nio.file.*;
import com.google.gson.Gson;

/** Integrated geometric checks for the access details shown in the fix13 feedback. */
public final class NativeAccessMarkingVerification {
    private static int checks;
    private static double largestHatchSpread;
    private static void check(boolean value,String message){checks++;if(!value)throw new AssertionError(message);}
    private record Scene(RoadGraph.Segment host,RoadGraph.Segment target,List<RoadGraph.Segment> roads) {
        RoadGraph.Segment mouthLink(){return roads.stream().filter(r->r.edge().form()!=null&&r.edge().form().kind()==RoadForm.Kind.ACCESS_LINK)
                .filter(r->r.start().socket()!=null||r.end().socket()!=null).findFirst().orElseThrow();}
    }
    private record Triangle(Point3 a,Point3 b,Point3 c,int color){
        List<Point3> points(){return List.of(a,b,c);}
        Point3 center(){return a.add(b).add(c).mul(1d/3);}
        RoadEnvelope.Deck deck(){return new RoadEnvelope.Deck(a,b,c,0,-1);}
    }
    private static Point3 rotate(Point3 p,double yaw){
        double c=Math.cos(yaw),s=Math.sin(yaw);return new Point3(p.x()*c-p.z()*s,p.y(),p.x()*s+p.z()*c);
    }
    private static Scene scene(boolean hostBackwards,boolean drawBackwards,boolean below,boolean leftHand,double yaw,boolean split){
        var profile=DrawnAccessVerification.profile("o6_green");if(leftHand)profile=StandardSections.mirror(profile);
        var a=new RoadGraph.Node(UUID.randomUUID(),rotate(new Point3(0,40,0),yaw));
        var b=new RoadGraph.Node(UUID.randomUUID(),rotate(new Point3(360,40,0),yaw));
        var host=DrawnAccessVerification.road(hostBackwards?b:a,hostBackwards?a:b,
                hostBackwards?DrawnAccessVerification.reverse(profile):profile,RoadGraph.Structure.GROUND);
        host=new RoadGraph.Segment(host.start(),host.end(),host.edge().withPaintPhase(1.17));
        var target=DrawnAccessVerification.road(new RoadGraph.Node(UUID.randomUUID(),rotate(new Point3(240,below?28:52,0),yaw)),
                new RoadGraph.Node(UUID.randomUUID(),rotate(new Point3(310,below?28:52,0),yaw)),profile,
                below?RoadGraph.Structure.OPEN_CUT:RoadGraph.Structure.ELEVATED);
        double station=hostBackwards?360-123.7:123.7;
        var drawn=DrawnAccessVerification.connector(host,station,target,hostBackwards,drawBackwards,false);
        var links=split?RoadJunctions.splitAtMeters(drawn,new double[]{drawn.ribbon().length()*.37}):List.of(drawn);
        return new Scene(host,target,DrawnAccess.plan(List.of(host),host,station,target,target.start().id(),links,DrawnAccessVerification.OWNER));
    }
    private static List<Triangle> paint(List<RoadGraph.Segment> roads){
        var out=new ArrayList<Triangle>();
        for(var road:roads)if(road.edge().form()!=null&&road.edge().form().kind()==RoadForm.Kind.ACCESS_HOST)
            for(var f:road.edge().form().faces())if(f.layer()==RoadForm.Layer.PAINT){
                var o=road.start().position();out.add(new Triangle(o.add(f.a()),o.add(f.b()),o.add(f.c()),f.color()));
            }
        return out;
    }
    private static RoadGraph.Segment receiving(RoadGraph.Segment host,List<RoadGraph.Segment> roads,Point3 at){
        return roads.stream().filter(r->r.edge().alignment().equals(host.edge().alignment()))
                .min(Comparator.comparingDouble(r->{var path=r.ribbon();return path.station(Gantries.project(path,at)).center().distance(at);})).orElseThrow();
    }
    private static double along(Point3 a,Point3 b){return a.x()*b.x()+a.z()*b.z();}
    private static Point3 unit(Point3 p){return p.mul(1/Math.hypot(p.x(),p.z()));}
    private static Point3 forward(RoadRibbon.Station row){return unit(new Point3(row.rightZ(),0,-row.rightX()));}
    private static double lateral(RoadRibbon.Station row,Point3 p){return along(p.sub(row.center()),unit(new Point3(row.rightX(),0,row.rightZ())));}
    private static boolean covered(List<Triangle> paint,Point3 p){
        var origin=p.add(new Point3(0,.1,0));return paint.stream().anyMatch(t->t.deck().ray(origin,new Point3(0,-1,0))<.101);
    }
    private static boolean connected(Triangle a,Triangle b){
        return a.points().stream().anyMatch(p->b.points().stream().anyMatch(q->p.distance(q)<.005));
    }
    private static List<List<Triangle>> groups(List<Triangle> source){
        var remaining=new ArrayList<>(source);var result=new ArrayList<List<Triangle>>();
        while(!remaining.isEmpty()){
            var group=new ArrayList<Triangle>();group.add(remaining.remove(remaining.size()-1));
            for(int i=0;i<group.size();i++)for(var it=remaining.iterator();it.hasNext();){
                var next=it.next();if(connected(group.get(i),next)){group.add(next);it.remove();}
            }
            result.add(group);
        }
        return result;
    }
    /** Also replaces the older three-bars-only assertion in the original appearance checks. */
    static int shortNoses(RoadGraph.Segment host,List<RoadGraph.Segment> roads,RoadGraph.Segment link){
        int before=checks;var source=host.ribbon();var lp=link.ribbon();boolean starts=link.start().socket()!=null;
        var mouth=lp.station(starts?0:lp.length());double station=Gantries.project(source,mouth.center());
        var frame=source.station(station);var axis=forward(mouth).mul(starts?1:-1);
        double sign=Math.signum(along(axis,forward(frame)));var all=paint(roads);
        for(int side:new int[]{-1,1}){
            var at=receiving(host,roads,source.station(station-sign*.05).center());var atPath=at.ribbon();
            var lane=LaneTapers.lanes(at.edge().profile()).stream().filter(l->l.id().startsWith("access_through_")&&Math.signum(l.center())==side).findFirst().orElseThrow();
            double boundary=lane.center()-side*lane.width()/2;
            var row=atPath.station(Gantries.project(atPath,frame.center()));var base=row.at(boundary);
            var ends=List.of(mouth.at(-link.edge().profile().width()/2),mouth.at(link.edge().profile().width()/2));
            var edge=ends.stream().min(Comparator.comparingDouble(p->p.distance(base))).orElseThrow();
            double gap=lateral(frame,edge)-lateral(frame,base);
            double length=Math.min(8,Math.max(3,Math.abs(gap)*6));var normal=unit(new Point3(frame.rightX(),0,frame.rightZ())).mul(Math.signum(gap));
            var hatches=new ArrayList<Triangle>();
            for(double d=.08;d<length-.08;d+=.17){
                var point=source.station(station-sign*d).center();var road=receiving(host,roads,point);var path=road.ribbon();
                var actual=path.station(Gantries.project(path,point));var boundaryPoint=actual.at(boundary);
                check(covered(all,boundaryPoint),"short nose has a gap in its solid separator boundary, side="+side+", from mouth="+d);
                double f=(length-d)/length,smooth=f*f*(3-2*f);
                var fork=boundaryPoint.add(new Point3(actual.rightX()*gap*smooth,gap*smooth*actual.crossGrade(),actual.rightZ()*gap*smooth));
                check(covered(all,fork),"short nose fork outline has a gap, side="+side+", from mouth="+d);
            }
            for(var t:all){
                var center=t.center();double d=Gantries.project(source,center);double u=length+(d-station)*sign;
                if(u<0||u>length)continue;
                var road=receiving(host,roads,source.station(d).center());var path=road.ribbon();var current=path.station(Gantries.project(path,center));
                double across=along(center.sub(current.at(boundary)),normal);double f=u/length,wide=Math.abs(gap)*f*f*(3-2*f);
                if(across<.105||across>wide-.105)continue;
                hatches.add(t);
                check(t.color()==RoadPaint.WHITE_COLOR,"new access paint uses inconsistent whites");
                for(var p:t.points())check(DrawnAccessVerification.decks(road).stream().anyMatch(deck->deck.ray(p.add(new Point3(0,.1,0)),new Point3(0,-1,0))<.101),
                        "nose stripe lies outside the actual receiving road surface");
            }
            var groups=groups(hatches);int meaningful=0;
            for(var group:groups){
                double area=group.stream().mapToDouble(t->Math.abs(t.deck().area())).sum();if(area<1e-6)continue;
                meaningful++;
                var spread=group.stream().flatMap(t->t.points().stream()).mapToDouble(p->along(p.sub(frame.center()),axis)-along(p.sub(frame.center()),normal)).summaryStatistics();
                double width=spread.getMax()-spread.getMin();largestHatchSpread=Math.max(largestHatchSpread,width);
                check(width<=.14*Math.sqrt(2)+1e-5,"nose diagonals do not share one physical slope: projected width="+width);
                check(area>.015,"nose hatch reduced to a tiny isolated fragment");
            }
            check(meaningful>=2&&meaningful<=3,"nose must contain two or three usable parallel diagonals, found "+meaningful);
        }
        return checks-before;
    }
    private static void closure(Scene scene){
        var source=scene.host.ribbon();var link=scene.mouthLink();var lp=link.ribbon();var mouth=lp.station(link.start().socket()!=null?0:lp.length());
        double station=Gantries.project(source,mouth.center());Double closed=null;
        for(var road:scene.roads)if(road.edge().form()!=null&&road.edge().form().kind()==RoadForm.Kind.ACCESS_HOST)
            for(var f:road.edge().form().faces())if(f.layer()==RoadForm.Layer.METAL&&f.solidDepth()>.1){
                var origin=road.start().position();var p=List.of(origin.add(f.a()),origin.add(f.b()),origin.add(f.c()));
                var ds=p.stream().mapToDouble(v->Gantries.project(source,v)).summaryStatistics();
                var frame=source.station(ds.getAverage());var xs=p.stream().mapToDouble(v->lateral(frame,v)).summaryStatistics();
                if(ds.getMax()-ds.getMin()<.3&&xs.getMax()-xs.getMin()>scene.host.edge().profile().width()*.6)closed=ds.getAverage();
            }
        check(closed!=null,"no closed transverse access end found");
        double upstream=Math.signum(closed-station);var flow=upstream>0?CrossSection.Flow.REVERSE:CrossSection.Flow.FORWARD;
        double side=Math.signum(LaneTapers.lanes(scene.host.edge().profile()).stream().filter(l->l.flow()==flow).mapToDouble(LaneTapers.Lane::center).average().orElseThrow());
        var ground=scene.roads.stream().filter(r->r.edge().alignment().equals(scene.host.edge().alignment()))
                .flatMap(r->DrawnAccessVerification.decks(r).stream()).toList();
        var closureFrame=source.station(closed);var approachAxis=forward(closureFrame).mul(-upstream);
        var hatchNormal=unit(new Point3(closureFrame.rightX(),0,closureFrame.rightZ())).mul(side);
        int incoming=0,outgoing=0;Triangle firstOutgoing=null;
        for(var t:paint(scene.roads)){
            var ds=t.points().stream().mapToDouble(p->Gantries.project(source,p)).summaryStatistics();double d=(ds.getAverage()-closed)*upstream;
            if(d<2||d>32)continue;
            var frame=source.station(ds.getAverage());var xs=t.points().stream().mapToDouble(p->lateral(frame,p)).summaryStatistics();
            // Inspect well inside the new island. A leftover old lane dash here
            // has a several-metre projection, unlike the common .32 m diagonal ink.
            var receiver=receiving(scene.host,scene.roads,frame.center());var receivingPath=receiver.ribbon();
            var rr=receivingPath.station(Gantries.project(receivingPath,frame.center()));
            var actualLanes=LaneTapers.lanes(receiver.edge().profile());
            var aux=actualLanes.stream().filter(l->l.flow()==flow&&l.id().startsWith("access_through_")).findFirst().orElseThrow();
            double inner=actualLanes.stream().filter(l->l.flow()==flow&&!l.id().startsWith("access_through_"))
                    .mapToDouble(l->side>0?l.center()-l.width()/2:l.center()+l.width()/2)
                    .reduce(side>0?Double::min:Double::max).orElseThrow()+side*.14;
            double outer=aux.center()-side*aux.width()/2-side*.14;
            double across=along(t.center().sub(rr.at(inner)),hatchNormal);
            double span=along(rr.at(outer).sub(rr.at(inner)),hatchNormal);
            double fraction=1-(d-.22)/(44-.22);
            if(across>.4&&across<span*fraction-.4){
                var spread=t.points().stream().mapToDouble(p->along(p,approachAxis)-along(p,hatchNormal)).summaryStatistics();
                check(spread.getMax()-spread.getMin()<=.32*Math.sqrt(2)+1e-5,
                        "old lane paint remains inside the closed-end hatched island");
            }
            // The outer shoulder itself curves back after the access. It is not
            // a hatch across any of the inner carriageway's former travel lanes.
            if(Math.abs(xs.getAverage())>scene.host.edge().profile().width()/2-.5)continue;
            if(ds.getMax()-ds.getMin()<.25||xs.getMax()-xs.getMin()<.25)continue;
            if(side*xs.getAverage()>0)incoming++;else {outgoing++;if(firstOutgoing==null)firstOutgoing=t;}
            for(var p:t.points())check(ground.stream().anyMatch(deck->deck.ray(p.add(new Point3(0,.1,0)),new Point3(0,-1,0))<.101),
                    "closed-end approach paint has no actual pavement under it: "+p);
        }
        check(incoming>=8,"closed access end has no long hatched approach in the incoming carriageway");
        check(outgoing==0,"closed-end hatching incorrectly blocks the leaving carriageway: "+outgoing+" / incoming="+incoming+" side="+side+" / "+firstOutgoing);
    }
    private static boolean dashed(List<RoadPaint.Strip> strips,double x,double station){
        return strips.stream().anyMatch(s->Math.abs((s.left()+s.right())/2-x)<1e-7&&station>s.a().length()+1e-8&&station<s.b().length()-1e-8);
    }
    private static void phases(Scene scene){
        var host=scene.host;var hostPath=host.ribbon();var mouthLink=scene.mouthLink();boolean starts=mouthLink.start().socket()!=null;
        var mouth=mouthLink.ribbon().station(starts?0:mouthLink.ribbon().length());double station=Gantries.project(hostPath,mouth.center());
        double hostSign=Math.signum(along(forward(mouth).mul(starts?1:-1),forward(hostPath.station(station))));
        var hostLine=RoadPaint.lines(host.edge().profile()).stream().filter(l->RoadPaint.dividerFlow(host.edge().profile(),l.key())!=CrossSection.Flow.NONE).findFirst().orElseThrow();
        var hostPaint=RoadPaint.strips(host,hostPath,hostPath);
        var links=scene.roads.stream().filter(r->r.edge().form()!=null&&r.edge().form().kind()==RoadForm.Kind.ACCESS_LINK).toList();
        double total=links.stream().mapToDouble(r->r.ribbon().length()).sum(),before=0;
        for(var link:links){
            var path=link.ribbon();var lines=RoadPaint.lines(link.edge().profile());
            var line=lines.stream().filter(l->RoadPaint.dividerFlow(link.edge().profile(),l.key())!=CrossSection.Flow.NONE).findFirst().orElseThrow();
            var paint=RoadPaint.strips(link,path,path);
            for(double d=.173;d<path.length();d+=.437){
                double fromMouth=starts?before+d:total-before-d;
                double sourceStation=station+hostSign*fromMouth;
                if(sourceStation<0||sourceStation>hostPath.length())continue;
                check(dashed(paint,line.x(),d)==dashed(hostPaint,hostLine.x(),sourceStation),
                        "access dash on/off interval resets or reverses at the ground connection / split: "+fromMouth);
            }
            before+=path.length();
        }
    }
    public static int run(){
        checks=0;largestHatchSpread=0;
        for(boolean reverse:List.of(false,true))for(boolean below:List.of(false,true)){
            var s=scene(reverse,reverse,below,false,0,false);shortNoses(s.host,s.roads,s.mouthLink());closure(s);phases(s);
        }
        for(boolean hostBackwards:List.of(false,true))for(boolean drawBackwards:List.of(false,true)){
            var s=scene(hostBackwards,drawBackwards,false,false,.61,true);shortNoses(s.host,s.roads,s.mouthLink());closure(s);phases(s);
        }
        var left=scene(false,false,true,true,.38,false);shortNoses(left.host,left.roads,left.mouthLink());closure(left);phases(left);
        return checks;
    }
    private static void export(Path output)throws Exception{
        var scene=scene(false,false,false,false,0,false);var surfaces=new ArrayList<Map<String,Object>>();
        for(var road:scene.roads){
            var form=road.edge().form();var origin=road.start().position();
            if(form!=null&&!form.faces().isEmpty())for(var f:form.faces())surfaces.add(Map.of("layer",f.layer().name(),"color",f.color(),
                    "points",List.of(origin.add(f.a()),origin.add(f.b()),origin.add(f.c()))));
            else{
                for(var d:RoadEnvelope.decks(road.ribbon(),road.edge().profile(),0))surfaces.add(Map.of("layer","DECK","color",0x666666,"points",List.of(d.a(),d.b(),d.c())));
                for(var p:RoadPaint.strips(road,road.ribbon(),road.ribbon()))surfaces.add(Map.of("layer","PAINT","color",p.color(),
                        "points",List.of(p.a().at(p.left()),p.a().at(p.right()),p.b().at(p.right()),p.b().at(p.left()))));
            }
        }
        output.toAbsolutePath().getParent().toFile().mkdirs();
        Files.writeString(output,new Gson().toJson(Map.of("description","Actual generated six-lane green-median native access surfaces; no illustrative geometry",
                "mouth",scene.mouthLink().start().position(),"surfaces",surfaces)));
    }
    public static void main(String[] args)throws Exception{
        if(args.length==2&&args[0].equals("--export")){export(Path.of(args[1]));return;}
        System.out.println("Native access marking checks="+run()+", largest short-hatch normal spread="+largestHatchSpread);
    }
    private NativeAccessMarkingVerification(){}
}
