package com.sora.splineroads.graph;

import com.sora.splineroads.editor.SpatialRoads;
import java.util.*;

/** User-visible access details must follow the same road, gap and collision geometry. */
public final class NativeAccessAppearanceVerification {
    private static int checks;
    private static void check(boolean value,String why){checks++;if(!value)throw new AssertionError(why);}
    private record Scene(RoadGraph.Segment host,RoadGraph.Segment target,List<RoadGraph.Segment> roads,
                         RoadGraph.Segment link,SpatialRoads index) implements AutoCloseable {
        public void close(){index.close();}
        RoadGraph.Segment receiving(double x){return roads.stream().filter(r->r.edge().alignment().equals(host.edge().alignment()))
                .filter(r->x>=Math.min(r.start().position().x(),r.end().position().x())-1e-7&&
                        x<=Math.max(r.start().position().x(),r.end().position().x())+1e-7).findFirst().orElseThrow();}
    }
    private static Scene scene(boolean reverseHost,boolean reverseDraw,boolean below,String access){
        var source=DrawnAccessVerification.profile("o6_green");
        var a=DrawnAccessVerification.node(0,40,0);var b=DrawnAccessVerification.node(360,40,0);
        var host=DrawnAccessVerification.road(reverseHost?b:a,reverseHost?a:b,
                reverseHost?DrawnAccessVerification.reverse(source):source,RoadGraph.Structure.GROUND);
        var target=DrawnAccessVerification.road(DrawnAccessVerification.node(240,below?28:52,0),
                DrawnAccessVerification.node(310,below?28:52,0),DrawnAccessVerification.profile(access),
                below?RoadGraph.Structure.OPEN_CUT:RoadGraph.Structure.ELEVATED);
        double station=reverseHost?240:120;
        var drawn=DrawnAccessVerification.connector(host,station,target,reverseHost,reverseDraw,false);
        var roads=DrawnAccess.plan(List.of(host),host,station,target,target.start().id(),List.of(drawn),DrawnAccessVerification.OWNER);
        var index=new SpatialRoads();for(var r:roads)index.install(r);index.install(target);
        return new Scene(host,target,roads,DrawnAccessVerification.link(roads),index);
    }
    private static boolean above(List<RoadFixtures.Part> parts,Point3 at,RoadFixtures.Surface material){
        return parts.stream().filter(p->p.surface()==material).flatMap(p->p.collision().stream())
                .anyMatch(f->f.ray(at.add(new Point3(0,3,0)),new Point3(0,-1,0))<2.8);
    }
    private static void matchedMedianAndEarlyLanes(boolean backwards){
        try(var s=scene(backwards,backwards,false,"o6_green")){
            for(double x:new double[]{116,119.9}){
                var piece=s.receiving(x);var fixtures=s.index.fixtures(piece.edge().id());
                check(above(fixtures,new Point3(x,40,0),RoadFixtures.Surface.LEAVES),
                        "matching planted median was unnecessarily opened before the slope, x="+x+", reversed="+backwards);
            }
            var path=s.link.ribbon();boolean entrance=s.link.start().socket()!=null;
            var at=path.station(entrance?.1:path.length()-.1);
            check(above(s.index.fixtures(s.link.edge().id()),at.center(),RoadFixtures.Surface.LEAVES),
                    "matching divider does not continue across the native access socket");
            var widened=s.receiving(114);var row=widened.ribbon().station(Gantries.project(widened.ribbon(),new Point3(114,40,0)));
            var extra=LaneTapers.lanes(widened.edge().profile()).stream().filter(l->l.id().startsWith("access_through_")).toList();
            check(extra.size()==2,"both directional through lanes must already exist before the fork");
            for(var lane:extra)check(Math.abs(row.at(lane.center()-lane.width()/2).distance(row.at(lane.center()+lane.width()/2))-lane.width())<1e-6,
                    "through lane is still tapered only six metres before the fork");
            assertMouthClear(s);
        }
    }
    private static void assertMouthClear(Scene s){
        var path=s.link.ribbon();var row=path.station(s.link.start().socket()!=null?0:path.length());
        var forward=new Point3(row.rightZ(),0,-row.rightX());var obstacles=new ArrayList<RoadEnvelope.Deck>();
        for(var road:s.roads)if(road.edge().alignment().equals(s.host.edge().alignment())){
            obstacles.addAll(DrawnAccessVerification.decks(road));
            for(var p:s.index.fixtures(road.edge().id()))obstacles.addAll(p.collision());
            if(road.edge().form()!=null)obstacles.addAll(road.edge().form().fixtureContacts(road.start().position()));
        }
        for(double along:new double[]{-.1,0,.1})for(var lane:LaneTapers.lanes(s.link.edge().profile()))for(double fraction:new double[]{-.35,0,.35}){
            var p=row.at(lane.center()+fraction*lane.width()).add(forward.mul(along));
            for(var obstacle:obstacles){
                var h=obstacle.heights(p.x()-.25,p.z()-.25,p.x()+.25,p.z()+.25);
                if(h!=null&&h[1]>p.y()+.22+1e-7&&h[0]-obstacle.thickness()<p.y()+5)
                    throw new AssertionError("access decoration obstructs the actual travelled mouth: "+p+" / "+obstacle);
            }
            check(true,"mouth clearance");
        }
    }
    private static void incompatibleMedian(boolean below){
        try(var s=scene(false,false,below,"o2_yellow")){
            var far=s.receiving(116);var mouth=s.receiving(119.9);
            check(above(s.index.fixtures(far.edge().id()),new Point3(116,40,0),RoadFixtures.Surface.LEAVES),
                    "an incompatible median still removes a blanket eight metres of greenery");
            check(!above(s.index.fixtures(mouth.edge().id()),new Point3(119.9,40,0),RoadFixtures.Surface.LEAVES),
                    "necessary median opening was filled back across the yellow-line access lanes");
            assertMouthClear(s);
        }
    }
    private static void guardsNoseAndEndCaps(boolean backwards){
        try(var s=scene(backwards,backwards,false,"o6_green")){
            var path=s.link.ribbon();boolean first=s.link.start().socket()!=null;var at=path.station(first?1:path.length()-1);
            var fixtures=s.index.fixtures(s.link.edge().id());double half=s.link.edge().profile().width()/2;
            for(int side:new int[]{-1,1}){
                var probe=at.at(side*(half-.21)).add(new Point3(0,2,0));
                check(fixtures.stream().filter(p->p.surface()==RoadFixtures.Surface.METAL).flatMap(p->p.collision().stream())
                        .anyMatch(f->f.ray(probe,new Point3(0,-1,0))<1.5),
                        "native slope guard starts only after the bridge-support survey, side="+side);
            }
            int noses=0;RoadForm.Face cross=null;Point3 origin=null;
            for(var road:s.roads){
                var form=road.edge().form();if(form==null||form.kind()!=RoadForm.Kind.ACCESS_HOST)continue;
                for(var face:form.faces()){
                    var a=face.a().add(road.start().position());var b=face.b().add(road.start().position());var c=face.c().add(road.start().position());
                    var center=a.add(b).add(c).mul(1d/3);
                    if(face.layer()==RoadForm.Layer.PAINT&&center.x()>118&&center.x()<119.2&&Math.abs(center.z())>14.02&&Math.abs(center.z())<14.4)
                        noses|=center.z()<0?1:2;
                    if(face.layer()==RoadForm.Layer.METAL&&face.solidDepth()>.1&&
                            Math.max(a.x(),Math.max(b.x(),c.x()))-Math.min(a.x(),Math.min(b.x(),c.x()))<.2&&
                            Math.max(a.z(),Math.max(b.z(),c.z()))-Math.min(a.z(),Math.min(b.z(),c.z()))>20){cross=face;origin=road.start().position();}
                }
            }
            check(noses==3,"both short painted noses must join the access edges before the physical fork");
            check(cross!=null,"closed end of the displaced surface carriageways has no transverse solid guard");
            double closedX=(cross.a().x()+cross.b().x()+cross.c().x())/3+origin.x();
            boolean cap=false;
            for(var road:s.roads)if(road.edge().alignment().equals(s.host.edge().alignment()))
                for(var part:s.index.fixtures(road.edge().id()))if(part.surface()==RoadFixtures.Surface.CONCRETE&&
                        Math.abs(part.a().x()-part.b().x())<.05&&Math.abs(part.a().z()-part.b().z())>2.5&&
                        Math.abs((part.a().x()+part.b().x())/2-closedX)<.4)cap=true;
            check(cap,"exposed median end at a split form boundary still shows uncapped soil");
            for(var road:s.roads)if(road.edge().form()!=null)
                check(road.edge().form().equals(RoadForm.decode(road.edge().form().encode())),"access detail lost in save/reload");
            assertNoseHatching(s);
        }
    }
    private static void assertNoseHatching(Scene scene){
        checks+=NativeAccessMarkingVerification.shortNoses(scene.host,scene.roads,scene.link);
    }
    private static void curvedNoseHatching(){
        var profile=DrawnAccessVerification.profile("o6_green");
        var a=DrawnAccessVerification.node(0,40,0);var b=DrawnAccessVerification.node(360,40,0);
        var curve=new RoadCurve(a.position(),new Point3(120,40,30),new Point3(240,40,-30),b.position());
        var host=DrawnAccessVerification.road(a,b,curve,profile,RoadGraph.Structure.GROUND);
        var row=host.ribbon().station(120);var forward=new Point3(row.rightZ(),0,-row.rightX());
        var target=DrawnAccessVerification.road(new RoadGraph.Node(UUID.randomUUID(),row.center().add(forward.mul(120)).add(new Point3(0,12,0))),
                new RoadGraph.Node(UUID.randomUUID(),row.center().add(forward.mul(180)).add(new Point3(0,12,0))),profile,RoadGraph.Structure.ELEVATED);
        var drawn=DrawnAccessVerification.connector(host,120,target,false,false,false);
        var roads=DrawnAccess.plan(List.of(host),host,120,target,target.start().id(),List.of(drawn),DrawnAccessVerification.OWNER);
        var index=new SpatialRoads();for(var road:roads)index.install(road);index.install(target);
        try(var scene=new Scene(host,target,roads,DrawnAccessVerification.link(roads),index)){assertNoseHatching(scene);}
    }
    public static int run(){
        checks=0;matchedMedianAndEarlyLanes(false);matchedMedianAndEarlyLanes(true);
        incompatibleMedian(false);incompatibleMedian(true);
        guardsNoseAndEndCaps(false);guardsNoseAndEndCaps(true);
        curvedNoseHatching();
        return checks;
    }
    public static void main(String[] args){System.out.println("Native access appearance checks="+run());}
    private NativeAccessAppearanceVerification(){}
}
