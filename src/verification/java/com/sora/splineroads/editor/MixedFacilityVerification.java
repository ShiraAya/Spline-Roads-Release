package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import static com.sora.splineroads.graph.CrossSection.Kind.*;
import static com.sora.splineroads.graph.RoadFixtures.Surface.*;

/** Exercise the real joined ribbons and contacts, including the ends of short surviving islands. */
public final class MixedFacilityVerification {
    private static final Point3 DOWN=new Point3(0,-1,0);
    private static long seq;
    private static int checks;
    private static void check(boolean ok,String why){checks++;if(!ok)throw new AssertionError(why);}
    private static UUID id(){return new UUID(100,++seq);}
    private static RoadGraph.Node node(double x,double z){return new RoadGraph.Node(id(),new Point3(x,0,z));}
    private static RoadGraph.Segment road(RoadGraph.Node a,RoadGraph.Node b,CrossSection section){
        var c=RoadCurve.line(a.position(),b.position());
        return new RoadGraph.Segment(a,b,new RoadGraph.Edge(id(),id(),a.id(),b.id(),c.out(),c.in(),
                section.withLighting(StreetLights.Config.OFF),5,RoadGraph.Structure.GROUND));
    }
    private static CrossSection profile(int lanes,String median,CrossSection.Kind side,int sign,double width){
        var p=StandardSections.divided(lanes,CrossSection.RoadClass.ORDINARY,median);
        if(side==null)return p;
        var bands=new ArrayList<>(p.bands());
        bands.add(sign<0?1:bands.size()-1,StandardSections.band("edge_"+seq,side,CrossSection.Flow.NONE,width));
        return new CrossSection("test_"+seq,1,bands);
    }
    private static boolean hit(List<RoadEnvelope.Deck> faces,Point3 p){
        var high=p.add(new Point3(0,3,0));
        return faces.stream().anyMatch(f->f.ray(high,DOWN)<2.99);
    }
    private static boolean post(RoadFixtures.Part p){return p.surface()==METAL&&p.a().equals(p.b());}
    private static double distance(Point3 a,Point3 b){return Math.hypot(a.x()-b.x(),a.z()-b.z());}
    private static void checkParts(List<RoadFixtures.Part> parts){
        var beams=parts.stream().filter(p->p.surface()==METAL&&!post(p)).toList();
        var posts=new HashSet<Point3>();
        var curbCorners=new ArrayList<Point3>();
        var beamEnds=new HashMap<Point3,Integer>();
        for(var part:parts){
            if(part.surface()==CONCRETE&&part.height()==.35&&Math.abs(part.width()-.2)<1e-7)
                curbCorners.addAll(part.bottom());
            if(part.surface()==METAL&&part.height()==.1)for(var point:List.of(part.a(),part.b()))
                beamEnds.merge(point,1,Integer::sum);
        }
        for(var part:parts){
            if(post(part)){
                check(posts.add(part.a()),"duplicate post "+part.a());
                check(beams.stream().anyMatch(b->distance(b.a(),part.a())<1e-6||distance(b.b(),part.a())<1e-6),
                        "post without a beam "+part.a());
            }
            if(part.surface()==CONCRETE&&part.height()==.35&&part.width()<.19){
                long corners=part.bottom().stream().filter(c->curbCorners.stream().anyMatch(q->q.distance(c)<1e-6)).count();
                check(corners>=2,"bare end cap "+part);
            }
            for(var face:part.collision()){
                var a=face.a().sub(face.c());var b=face.b().sub(face.c());
                check(Math.abs(a.x()*b.z()-a.z()*b.x())>1e-10,"empty collision face "+part);
            }
        }
        for(var entry:beamEnds.entrySet())if(entry.getValue()==1)
            check(posts.stream().anyMatch(p->distance(p,entry.getKey())<1e-6),"bare beam "+entry.getKey());
    }
    private static void pair(int lanes,String from,String to,CrossSection.Kind side,boolean keep,
                             int sign,double angle,int reverse){
        var v=node(0,0);var u=node(-60,0);var w=node(60*Math.cos(angle),60*Math.sin(angle));
        boolean flip=(reverse&1)!=0,back=(reverse&2)!=0;
        var p=profile(lanes,from,side,flip?-sign:sign,side==NOISE_WALL?.4:2);
        var q=profile(2,to,keep?side:null,back?-sign:sign,side==NOISE_WALL?.4:1);
        var a=flip?road(v,u,p):road(u,v,p);var b=back?road(w,v,q):road(v,w,q);
        var one=SpatialRoads.Geometry.of(a);var two=SpatialRoads.Geometry.of(b);
        try(var index=new SpatialRoads()){
            index.replaceGeometry(List.of(),List.of(one,two));
            var path=index.ribbon(a.edge().id());
            var parts=new ArrayList<>(index.fixtures(a.edge().id()));parts.addAll(index.fixtures(b.edge().id()));
            checkParts(parts);
            var contacts=new ArrayList<>(index.roadsideContacts(a.edge().id()));contacts.addAll(index.roadsideContacts(b.edge().id()));
            var joint=path.station(flip?0:path.length());
            var median=joint.at((flip?sign:-sign)*(side==NOISE_WALL?.2:1));
            if(to.equals("yellow")){
                check(!hit(contacts,median),"zero-width divider still collides");
                if(lanes>2)check(!hit(contacts,joint.at((flip?-sign:sign)*(p.width()/2-.5))),"zero-width side still collides");
            }else if(from.equals(to)){
                check(hit(contacts,median),"missing continuing median");
                if(from.equals("rail"))check(parts.stream().filter(MixedFacilityVerification::post)
                        .filter(t->distance(t.a(),median)<1e-6).count()==1,"join must own one post");
                else check(parts.stream().filter(t->t.surface()==SOIL)
                        .filter(t->Math.min(distance(t.a(),median),distance(t.b(),median))<1e-6).count()==2,"bed capped at join");
            }
            if(keep){
                var inner=joint.at((flip?-sign:sign)*(p.width()/2-(side==NOISE_WALL?.9:2.5)));
                var shared=inner.mix(joint.at((flip?-sign:sign)*(p.width()/2-.5)),lanes==2&&side!=NOISE_WALL?.25:.5);
                check(hit(contacts,shared),"side fixture seam "+side+" "+lanes+" "+reverse);
                if(side==BARRIER)check(parts.stream().filter(MixedFacilityVerification::post)
                        .filter(t->distance(t.a(),shared)<1e-6).count()==1,"side rail joint lost");
                if(side==PLANTING)check(parts.stream().filter(t->t.surface()==SOIL)
                        .filter(t->Math.min(distance(t.a(),shared),distance(t.b(),shared))<1e-6).count()==2,"side bed seam capped");
            }
            for(double d:new double[]{.05,.5,1,2,3,5,7,10,14,18,24}){
                var row=path.station(flip?d:path.length()-d);
                for(var lane:LaneTapers.lanes(p))if(LaneTapers.physicalWidth(lane,row)>.8)
                    for(double f:new double[]{-.4,0,.4})check(!hit(contacts,row.at(lane.center()+f*lane.width())),"obstructed usable lane");
            }
            if(angle==0&&reverse==0){
                index.replaceGeometry(List.of(b.edge().id()),List.of());
                check(hit(index.roadsideContacts(a.edge().id()),new Point3(-.13,0,-sign*(side==NOISE_WALL?.2:1))),"removed neighbor left stale taper");
                index.replaceGeometry(List.of(),List.of(two));
                check(index.fixtures(a.edge().id()).equals(parts.subList(0,index.fixtures(a.edge().id()).size())),"non-repeatable rebuild");
            }
        }
    }
    private static void openings(String kind){
        var p=profile(4,kind,null,0,0);var s=road(node(0,0),node(60,0),p);
        var path=MedianTransitions.join(s.ribbon(),p,false,CrossSection.TWO_LANE,false)
                .withCrossingRange(p,52,53,x->true).withCrossingRange(p,53.2,54,x->true);
        var parts=Streetscape.parts(s,path,List.of());
        checkParts(parts);
        var faces=parts.stream().flatMap(t->t.collision().stream()).toList();
        for(double x:new double[]{52.001,52.5,52.999,53.201,53.6,53.999})
            check(!hit(faces,new Point3(x,0,0)),"fixture over a real opening at "+x);
        check(hit(faces,new Point3(53.1,0,0)),"short island disappeared");
        check(parts.stream().anyMatch(t->t.a().x()>=53&&t.b().x()<=53.2&&t.b().x()>t.a().x()
                &&(kind.equals("green")?t.surface()==SOIL:t.surface()==METAL)),"island contains only terminals");
    }
    private static void wallOpening(){
        var p=profile(2,"yellow",NOISE_WALL,1,.4);
        var s=road(node(0,0),node(48,0),p);
        var path=s.ribbon().withRailOpening(p,16.04,20);
        var parts=Streetscape.parts(s,path,List.of());
        var faces=parts.stream().flatMap(t->t.collision().stream()).toList();
        for(double x:new double[]{16,16.05,19.99,20.1})
            check(hit(faces,path.station(x).at(p.width()/2-.7))==(x<16.04||x>20),"noise wall opening at "+x);
    }
    private static void narrowPartner(String kind,double width){
        var wide=profile(4,kind,null,0,0);
        var bands=new ArrayList<>(profile(2,kind,null,0,0).bands());
        var old=bands.get(2);
        bands.set(2,StandardSections.band("narrow",old.kind(),old.direction(),width));
        var v=node(0,0);
        var a=road(node(-48,0),v,wide);
        var b=road(v,node(48,9),new CrossSection("narrow",1,bands));
        try(var index=new SpatialRoads()){
            index.replaceGeometry(List.of(),List.of(SpatialRoads.Geometry.of(a),SpatialRoads.Geometry.of(b)));
            var parts=new ArrayList<>(index.fixtures(a.edge().id()));parts.addAll(index.fixtures(b.edge().id()));
            for(var road:List.of(a,b)){
                var path=index.ribbon(road.edge().id());
                for(double d:new double[]{.01,.5,1,2,4,10})
                    check(hit(index.roadsideContacts(road.edge().id()),path.station(road==a?path.length()-d:d).center()),"narrow partner disconnected");
            }
            if(kind.equals("green"))check(parts.stream().filter(t->t.surface()==SOIL)
                    .filter(t->Math.min(distance(t.a(),v.position()),distance(t.b(),v.position()))<1e-6).count()==2,"narrow bed closed");
            else check(parts.stream().filter(MixedFacilityVerification::post).filter(t->distance(t.a(),v.position())<1e-6).count()==1,"narrow rail closed");
        }
    }
    public static int run(){
        checks=0;
        for(int order=0;order<4;order++)for(int sign:new int[]{-1,1})for(double angle:new double[]{0,Math.toRadians(sign*25)}){
            for(var side:List.of(BARRIER,PLANTING,NOISE_WALL)){
                pair(4,"rail","yellow",side,false,sign,angle,order);
                pair(6,"green","yellow",side,false,sign,angle,order);
                pair(4,"rail","rail",side,true,sign,angle,order);
                pair(2,"green","green",side,true,sign,angle,order);
            }
            pair(4,"rail","green",PLANTING,false,sign,angle,order);
            pair(4,"green","rail",BARRIER,false,sign,angle,order);
        }
        openings("green");openings("rail");wallOpening();
        narrowPartner("green",.35);narrowPartner("rail",.20);
        return checks;
    }
    public static void main(String[] args){System.out.println("Mixed facility checks="+run());}
    private MixedFacilityVerification(){}
}
