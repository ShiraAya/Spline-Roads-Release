package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import static com.sora.splineroads.graph.CrossSection.Kind.*;

/** The client mesh must cover the original footprint exactly once, with the
 * planter texture ending at the visible curb even between survey rows. */
public final class PlantingPavementVerification {
    private static final String GRASS="minecraft:grass_block",ASPHALT="splineroads:road/asphalt";
    private static long seq;
    private static int checks;
    private static void check(boolean ok,String why){checks++;if(!ok)throw new AssertionError(why);}
    private static UUID id(){return new UUID(911,++seq);}
    private static RoadGraph.Node node(double x,double z){return new RoadGraph.Node(id(),new Point3(x,0,z));}
    private static RoadGraph.Segment road(RoadGraph.Node a,RoadGraph.Node b,CrossSection p){
        var c=RoadCurve.line(a.position(),b.position());
        return new RoadGraph.Segment(a,b,new RoadGraph.Edge(id(),id(),a.id(),b.id(),c.out(),c.in(),
                p.withLighting(StreetLights.Config.OFF),5,RoadGraph.Structure.GROUND));
    }
    private static CrossSection profile(int lanes,String middle,int side,double width,String surface){
        var bands=new ArrayList<>(StandardSections.divided(lanes,CrossSection.RoadClass.ORDINARY,middle).bands());
        for(int i=0;i<bands.size();i++){
            var b=bands.get(i);
            if(b.kind()==MOTOR)bands.set(i,new CrossSection.Band(b.id(),MOTOR,b.direction(),b.width(),0,surface));
        }
        if(side!=0)bands.add(side<0?1:bands.size()-1,StandardSections.band("side",PLANTING,CrossSection.Flow.NONE,width));
        return new CrossSection("paving",1,bands);
    }
    private static double area(Point3 a,Point3 b,Point3 c){
        return Math.abs((b.x()-a.x())*(c.z()-a.z())-(b.z()-a.z())*(c.x()-a.x()))/2;
    }
    private static double area(JunctionFaces mesh){
        return mesh.quads().stream().filter(q->q.layer()==JunctionFaces.Layer.BAND)
                .mapToDouble(q->area(q.a(),q.b(),q.c())+area(q.a(),q.c(),q.d())).sum();
    }
    private static void material(JunctionFaces mesh,Point3 at,String expected){
        var eye=at.add(new Point3(0,1,0));var down=new Point3(0,-1,0);
        var hits=new ArrayList<String>();
        for(var q:mesh.quads())if(q.layer()==JunctionFaces.Layer.BAND){
            if(new RoadEnvelope.Deck(q.a(),q.b(),q.c(),0,0).ray(eye,down)<2||
                    new RoadEnvelope.Deck(q.a(),q.c(),q.d(),0,0).ray(eye,down)<2)hits.add(q.material());
        }
        check(!hits.isEmpty()&&hits.stream().allMatch(expected::equals),"expected "+expected+" at "+at+" found "+hits);
    }
    private static void pair(int side,int direction,int angle,String surface,boolean keep){
        var v=node(0,0);var u=node(-48,0);var w=node(48,angle);
        boolean flip=(direction&1)!=0,back=(direction&2)!=0;
        var p=profile(4,side==0?"green":"rail",flip?-side:side,2,surface);
        var q=profile(2,side==0&&keep?"green":"yellow",keep?(back?-side:side):0,.35,surface);
        var a=flip?road(v,u,p):road(u,v,p);var b=back?road(w,v,q):road(v,w,q);
        try(var index=new SpatialRoads()){
            index.installAll(List.of(a,b));
            try(var snapshot=index.prepareClientSnapshot(()->false)){
                var ready=snapshot.clientRoads().get(a.edge().id());var path=ready.path();
                double at=side*(p.width()/2-1.5);
                var raw=new JunctionFaces(path,p,List.of(),Map.of(),List.of());
                var mesh=new JunctionFaces(path,p,List.of(),Map.of(),List.of(),List.of(),ready.paving());
                check(Math.abs(area(mesh)-area(raw))<1e-7,"pavement gap or overlap");
                check(ready.path().equals(index.ribbon(a.edge().id()))&&ready.decks().equals(index.solid(a.edge().id())),"changed survey or contacts");
                check(ready.paint().equals(RoadPaint.strips(a,a.ribbon(),path,List.of())),"changed markings");
                double x=flip?-at:at;
                material(mesh,path.station(flip?25.47:path.length()-25.47).at(x),GRASS);
                if(keep){
                    material(mesh,path.station(flip?.27:path.length()-.27).at(x),GRASS);
                    var partner=snapshot.clientRoads().get(b.edge().id());
                    var other=new JunctionFaces(partner.path(),q,List.of(),Map.of(),List.of(),List.of(),partner.paving());
                    material(other,partner.path().station(back?partner.path().length()-.42:.42).at((back?-side:side)*(q.width()/2-.675)),GRASS);
                }else{
                    check(!ready.paving().isEmpty(),"taper was left grassy");
                    double tip=flip?ready.paving().stream().mapToDouble(PlantingPavement::to).max().orElseThrow()
                            :ready.paving().stream().mapToDouble(PlantingPavement::from).min().orElseThrow();
                    material(mesh,path.station(tip+(flip?-.05:.05)).at(x),surface);
                    material(mesh,path.station(tip+(flip?.05:-.05)).at(x),GRASS);
                    var row=path.station(tip);double half=side==0?1.5:1;
                    check(Math.abs(row.at(x+half).distance(row.at(x-half))-.48)<1e-5,"different material and planter endpoints");
                    index.remove(b.edge().id());
                    try(var solo=index.prepareClientSnapshot(()->false,snapshot.clientTopology())){
                        check(solo.clientRoads().get(a.edge().id()).paving().isEmpty(),"stale taper after removal");
                    }
                }
            }
        }
    }
    private static void openings(){
        var p=profile(4,"green",0,0,ASPHALT);var s=road(node(0,0),node(60,0),p);
        var path=MedianTransitions.join(s.ribbon(),p,false,CrossSection.TWO_LANE,false)
                .withCrossingRange(p,52,53,x->true).withCrossingRange(p,53.2,54,x->true);
        var cuts=new ArrayList<PlantingPavement>();
        Streetscape.parts(s,path,List.of(),(start,at)->false,null,start->null,cuts);
        var mesh=new JunctionFaces(path,p,List.of(),Map.of(),List.of(),List.of(),cuts);
        material(mesh,new Point3(52.3,0,0),ASPHALT);
        material(mesh,new Point3(53.1,0,0),GRASS);
        material(mesh,new Point3(53.5,0,0),ASPHALT);
        material(mesh,new Point3(59.6,0,0),ASPHALT);
    }
    private static void splitSurface(){
        // Sloping, non-planar source quad. Two cuts fall within a single render segment.
        var a=new Point3(0,0,0);var b=new Point3(1,0,0);var c=new Point3(1,1,1);var d=new Point3(0,0,1);
        var cuts=List.of(new PlantingPavement("bed",0,.2,0,0,0,0,ASPHALT),
                new PlantingPavement("bed",.2,.9,.2,.9,.1,1,ASPHALT),
                new PlantingPavement("bed",.9,1,0,0,0,0,ASPHALT));
        double[] areas=new double[2];
        PlantingPavement.emit(cuts,"bed",0,1,a,b,c,d,GRASS,(p,q,r,t,id)->{
            areas[id.equals(GRASS)?0:1]+=area(p,q,r)+area(p,r,t);
            for(var v:List.of(p,q,r,t))check(Math.abs(v.y()-Math.min(v.x(),v.z()))<1e-10,"changed original face plane");
        });
        check(Math.abs(areas[0]-.56)<1e-10&&Math.abs(areas[1]-.44)<1e-10,"split faces overlap or lose area");
    }
    public static void main(String[] args){
        for(int side:new int[]{-1,0,1})for(int direction=0;direction<4;direction++)for(int angle:new int[]{0,7,-7}){
            pair(side,direction,angle,ASPHALT,false);
            pair(side,direction,angle,"minecraft:andesite",false);
            pair(side,direction,angle,ASPHALT,true);
        }
        openings();splitSurface();
        System.out.println("Planting pavement checks="+checks);
    }
    private PlantingPavementVerification(){}
}
