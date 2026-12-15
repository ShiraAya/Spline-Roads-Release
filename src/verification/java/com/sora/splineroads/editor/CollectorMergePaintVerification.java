package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;

/** Inspect the final pavement and fixture paint where a loop leaves its collector. */
public final class CollectorMergePaintVerification {
    private static int checks,scenes,mouths;
    private static void check(boolean value,String message){checks++;if(!value)throw new AssertionError(message);}
    private static void quad(List<RoadEnvelope.Deck> out,Point3 a,Point3 b,Point3 c,Point3 d){
        out.add(new RoadEnvelope.Deck(a,b,c,0,-1));out.add(new RoadEnvelope.Deck(a,c,d,0,-1));
    }
    private static boolean contains(List<RoadEnvelope.Deck> faces,Point3 point){
        for(var face:faces){double hit=face.ray(point.add(new Point3(0,.2,0)),new Point3(0,-1,0));if(Double.isFinite(hit)&&hit<.4)return true;}
        return false;
    }
    /** Take the source mainline's actual paint position, independently of the fitter. */
    private static Point3 edge(RampMouths.Mouth mouth,double distance){
        var row=mouth.hostAt(distance);var profile=mouth.host().profileAt(row.length());
        double motor=RampMouths.motorEdge(profile,mouth.side());
        var line=RoadPaint.lines(profile).stream().min(Comparator.comparingDouble(l->Math.abs(l.x()-motor))).orElseThrow();
        return row.at(line.x()*mouth.host().profile().width()/profile.width()).add(new Point3(0,line.height(),0));
    }
    private static void scene(boolean mirror,boolean left){
        String label="mirror="+mirror+", left="+left;
        var style=InterchangeLayout.Style.CLOVERLEAF;
        var roads=InterchangeLayout.place(style,new UUID(0,213),new Point3(70,64,-40),.37,mirror,style.defaultLoops(),left,
            new InterchangeLayout.Options(4,CrossSection.RoadClass.ORDINARY,InterchangeLayout.Divider.GREEN,false)).roads();
        var geometry=RampMouths.layout(roads);var actual=new ArrayList<RoadEnvelope.Deck>();
        try(var spatial=new SpatialRoads()){
            roads.forEach(spatial::install);spatial.epoch();
            for(var road:roads){
                var id=road.edge().id();var path=spatial.ribbon(id);
                var mesh=new JunctionFaces(path,road.edge().profile(),RoadPaint.strips(road,road.ribbon(),path),
                    spatial.laneMasks(id),spatial.mouthPaint(id),spatial.goreMasks(id));
                for(var q:mesh.quads())if(q.layer()==JunctionFaces.Layer.PAINT)quad(actual,q.a(),q.b(),q.c(),q.d());
                for(var part:spatial.fixtures(id))if(part.surface()==RoadFixtures.Surface.ROAD_MARKING){var q=part.top();quad(actual,q.get(0),q.get(1),q.get(2),q.get(3));}
            }
        }
        int inspected=0;
        for(var mouth:geometry.mouths()){
            if(!mouth.ramp().pieces().get(0).edge().interchange().name().endsWith("环绕"))continue;
            check(!RampMouths.emergencyShoulder(mouth),"The ordinary collector fixture acquired an emergency shoulder: "+label);
            var collector=geometry.alignments().stream().filter(a->InterchangeLayout.weavingSide(a.profile())!=0)
                .filter(a->Math.min(a.fromEnd(true,0).center().distance(mouth.origin()),a.fromEnd(false,0).center().distance(mouth.origin()))<1e-5)
                .findFirst().orElseThrow(()->new AssertionError("Loop lost its collector endpoint: "+label));
            var expected=new ArrayList<RoadEnvelope.Deck>();
            for(var road:collector.pieces())for(var strip:RoadPaint.strips(road,road.ribbon(),road.ribbon()))
                quad(expected,strip.a().at(strip.left()),strip.a().at(strip.right()),strip.b().at(strip.right()),strip.b().at(strip.left()));
            int dash=0,gap=0;
            for(double d=-15.75;d<=-2.25;d+=.5){
                var point=edge(mouth,d);boolean painted=contains(expected,point);
                check(contains(actual,point)==painted,"Collector dash or gap overpainted before the real fork: "+label+", start="+mouth.start()+", d="+d);
                if(painted)dash++;else gap++;
                var row=mouth.hostAt(d);double length=Math.hypot(row.rightX(),row.rightZ());
                var side=new Point3(row.rightX()*.3/length,0,row.rightZ()*.3/length);
                check(!contains(actual,point.add(side))&&!contains(actual,point.sub(side)),
                    "A second parallel solid/dashed line survived beside the shared divider: "+label+", d="+d);
            }
            check(dash>=6&&gap>=6,"Both final dash and gap interiors must be inspected at the mainline paint coordinate: "+label+", dash="+dash+", gap="+gap);
            inspected++;mouths++;
        }
        check(inspected==8,"Not all four loop departures and arrivals were inspected: "+label+", count="+inspected);scenes++;
    }
    public static int run(){checks=scenes=mouths=0;for(boolean mirror:new boolean[]{false,true})for(boolean left:new boolean[]{false,true})scene(mirror,left);return checks;}
    public static void main(String[] args){run();System.out.println("Collector merge paint: "+scenes+" full layouts, "+mouths+" actual mouths, "+checks+" final-mesh checks");}
    private CollectorMergePaintVerification(){}
}
