package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;

/** A native entrance's retaining cap must cover its shallow nose without intruding into the lane. */
public final class NativeNoseClosureVerification {
    private static int checks;
    private static final UUID OWNER=new UUID(0,140141);
    private static void check(boolean ok,String why){checks++;if(!ok)throw new AssertionError(why);}
    private static Point3 rotate(Point3 p,double yaw){return new Point3(p.x()*Math.cos(yaw)-p.z()*Math.sin(yaw),p.y(),p.x()*Math.sin(yaw)+p.z()*Math.cos(yaw));}
    private static RoadGraph.Node node(Point3 p){return new RoadGraph.Node(UUID.randomUUID(),p);}
    private static RoadGraph.Segment road(RoadGraph.Node a,RoadGraph.Node b,RoadCurve c,CrossSection p,RoadGraph.Structure kind){
        return new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),OWNER,a.id(),b.id(),c.out(),c.in(),p,5,kind));
    }
    private static RoadGraph.Segment road(Point3 a,Point3 b,CrossSection p,RoadGraph.Structure kind){return road(node(a),node(b),RoadCurve.line(a,b),p,kind);}
    private static CrossSection reverse(CrossSection profile){
        var bands=new ArrayList<CrossSection.Band>();
        for(var band:profile.bands())bands.add(0,new CrossSection.Band(band.id(),band.kind(),band.direction()==CrossSection.Flow.FORWARD?CrossSection.Flow.REVERSE:band.direction()==CrossSection.Flow.REVERSE?CrossSection.Flow.FORWARD:band.direction(),band.width(),band.height(),band.material(),band.planting(),band.spacing(),band.tactile()));
        return new CrossSection(profile.id()+"_backwards",1,bands).withLighting(StreetLights.Config.OFF);
    }
    private static List<RoadEnvelope.Deck> decks(RoadGraph.Segment s){
        return s.edge().form()!=null&&!s.edge().form().faces().isEmpty()?s.edge().form().decks(s.start().position(),5):RoadEnvelope.decks(s.ribbon(),s.edge().profile(),5);
    }
    private static boolean candidate(RoadEnvelope.Deck d,Point3 p){return p.x()>=Math.min(d.a().x(),Math.min(d.b().x(),d.c().x()))-1e-7&&p.x()<=Math.max(d.a().x(),Math.max(d.b().x(),d.c().x()))+1e-7&&p.z()>=Math.min(d.a().z(),Math.min(d.b().z(),d.c().z()))-1e-7&&p.z()<=Math.max(d.a().z(),Math.max(d.b().z(),d.c().z()))+1e-7;}
    private static void scene(double yaw,boolean curved,boolean reverseDraw,double grade){
        var hp=StandardSections.divided(6,CrossSection.RoadClass.ORDINARY,"yellow").withLighting(StreetLights.Config.OFF);
        var tp=StandardSections.divided(2,CrossSection.RoadClass.ORDINARY,"yellow").withLighting(StreetLights.Config.OFF);
        var host=road(rotate(new Point3(0,60,0),yaw),rotate(new Point3(305,60+305*grade,0),yaw),hp,RoadGraph.Structure.GROUND);
        var target=road(rotate(new Point3(220,50+220*grade,0),yaw),rotate(new Point3(275,50+275*grade,0),yaw),tp,RoadGraph.Structure.OPEN_CUT);
        double station=130*Math.hypot(1,grade);var ground=node(DrawnAccess.landing(host,station,tp,reverseDraw));
        var start=ground.position();var end=target.start().position();var advance=rotate(new Point3(35,35*grade,0),yaw);
        var curve=curved?new RoadCurve(start,start.add(advance),end.sub(advance),end):RoadCurve.line(start,end);
        if(reverseDraw)curve=new RoadCurve(curve.end(),curve.in(),curve.out(),curve.start());
        var profile=reverseDraw?reverse(tp):tp;
        var drawn=road(reverseDraw?target.start():ground,reverseDraw?ground:target.start(),curve,profile,RoadGraph.Structure.AUTO);
        var roads=DrawnAccess.plan(List.of(host),host,station,target,target.start().id(),List.of(drawn),OWNER);
        var link=roads.stream().filter(r->r.edge().form()!=null&&r.edge().form().kind()==RoadForm.Kind.ACCESS_LINK).findFirst().orElseThrow();
        var path=link.ribbon();double half=link.edge().profile().width()/2;var hostDecks=new ArrayList<RoadEnvelope.Deck>();
        for(var road:roads)if(road!=link)hostDecks.addAll(decks(road));
        java.util.function.ToDoubleFunction<Point3> groundHeight=p->60+(p.x()*Math.cos(yaw)+p.z()*Math.sin(yaw))*grade;
        var spans=new ArrayList<RoadCut.Span>();
        for(int i=0;i<Math.ceil(path.length());i++){
            double to=Math.min(i+1,path.length());
            double left=ExcavationSurvey.accessWallHeight(path,i,to,half,-1,hostDecks,p->Math.max(0,groundHeight.applyAsDouble(p)-p.y()));
            double right=ExcavationSurvey.accessWallHeight(path,i,to,half,1,hostDecks,p->Math.max(0,groundHeight.applyAsDouble(p)-p.y()));
            if(left>0||right>0)spans.add(new RoadCut.Span(i,to,6,left,right,false));
        }
        var fittings=new ArrayList<RoadFixtures.Part>();
        RoadCut.fittings(fittings,path,link.edge().withExcavation(new RoadCut.Layout(true,spans)));
        var covered=new ArrayList<>(hostDecks);for(var part:fittings)covered.addAll(part.collision());covered.addAll(decks(link));
        for(double d=.075;d<12;d+=.3){
            var row=path.station(reverseDraw?path.length()-d:d);
            for(int side:new int[]{-1,1})for(double outward:new double[]{.1,.4,.8,1.2,1.5}){
                var at=row.at(side*half).add(new Point3(row.rightX(),0,row.rightZ()).mul(side*outward));
                double groundY=groundHeight.applyAsDouble(at);var ray=new Point3(at.x(),groundY+2,at.z());
                double hit=covered.stream().filter(f->candidate(f,at)).mapToDouble(f->f.ray(ray,new Point3(0,-1,0))).min().orElse(Double.POSITIVE_INFINITY);
                check(hit<2.6,"shallow entrance retains bare terrain instead of a wall/pavement cap: yaw="+yaw+", curved="+curved+", reverse="+reverseDraw+", d="+d+", lateral="+outward+", hit="+hit);
            }
            for(var lane:LaneTapers.lanes(link.edge().profile())){
                var at=row.at(lane.center());var ray=at.add(new Point3(0,2,0));
                boolean blocked=hostDecks.stream().filter(f->candidate(f,at)).anyMatch(f->f.ray(ray,new Point3(0,-1,0))<1.8);
                check(!blocked,"nose repair filled over a travelling lane");
            }
        }
        for(var part:fittings)for(var face:part.collision())
            check(hostDecks.stream().noneMatch(deck->RoadEnvelope.check(face,deck)!=null),"restored retaining cap pierces the neighbouring host slab");
    }
    public static int run(){checks=0;for(double yaw:new double[]{0,Math.toRadians(33)})for(boolean curve:new boolean[]{false,true})for(boolean backwards:new boolean[]{false,true})scene(yaw,curve,backwards,0);scene(.37,true,false,.02);return checks;}
    public static void main(String[] args){System.out.println("NativeNoseClosureVerification passed: "+run()+" checks");}
    private NativeNoseClosureVerification(){}
}
