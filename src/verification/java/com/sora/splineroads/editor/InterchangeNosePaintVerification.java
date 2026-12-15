package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;

/** The final painted union must not resurrect a host shoulder stripe inside a
 * gently graded loop landing. Original edge strips and generated gore are both inspected. */
public final class InterchangeNosePaintVerification {
    private static int checks,mouths,removed,retained;
    private static void check(boolean valid,String message){checks++;if(!valid)throw new AssertionError(message);}
    private static void quad(List<RoadEnvelope.Deck> out,Point3 a,Point3 b,Point3 c,Point3 d){
        out.add(new RoadEnvelope.Deck(a,b,c,0,0));out.add(new RoadEnvelope.Deck(a,c,d,0,0));
    }
    private static boolean contains(List<RoadEnvelope.Deck> faces,Point3 point){
        for(var face:faces){double t=face.ray(point.add(new Point3(0,.25,0)),new Point3(0,-1,0));if(Double.isFinite(t)&&t<.5)return true;}
        return false;
    }
    private static Point3 outline(RampMouths.Mouth mouth,double distance){
        var row=mouth.hostAt(distance);var profile=mouth.host().profileAt(row.length());
        var line=RoadPaint.lines(profile).stream().filter(l->l.key().startsWith("outer:")).min(Comparator.comparingDouble(l->Math.abs(l.x()-mouth.side()*profile.width()/2))).orElseThrow();
        return row.at(line.x()*mouth.host().profile().width()/profile.width()).add(new Point3(0,line.height(),0));
    }
    private static void scene(double angle,boolean mirror,boolean left){
        var style=InterchangeLayout.Style.CLOVER_INDIRECT;
        var roads=InterchangeLayout.place(style,new UUID(0,120612),new Point3(4500,-55,2500),angle,mirror,3,left,
            new InterchangeLayout.Options(4,CrossSection.RoadClass.HIGHWAY,InterchangeLayout.Divider.YELLOW,false)).roads();
        var actual=new ArrayList<RoadEnvelope.Deck>();var geometry=RampMouths.layout(roads);
        try(var index=new SpatialRoads()){
            index.installAll(roads);
            for(var road:roads){
                var id=road.edge().id();var path=index.ribbon(id);
                var mesh=new JunctionFaces(path,road.edge().profile(),RoadPaint.strips(road,road.ribbon(),path),index.laneMasks(id),index.mouthPaint(id),index.goreMasks(id));
                for(var q:mesh.quads())if(q.layer()==JunctionFaces.Layer.PAINT)quad(actual,q.a(),q.b(),q.c(),q.d());
                for(var part:index.fixtures(id))if(part.surface()==RoadFixtures.Surface.ROAD_MARKING){var q=part.top();quad(actual,q.get(0),q.get(1),q.get(2),q.get(3));}
            }
        }
        for(var mouth:geometry.mouths()){
            String name=mouth.ramp().pieces().get(0).edge().interchange().name();if(!name.endsWith("环绕"))continue;
            String label=name+" start="+mouth.start()+" angle="+angle+" mirror="+mirror+" left="+left;
            int inside=0,outside=0;
            for(double d=mouth.nose()-8;d<mouth.nose();d+=.25){
                var point=outline(mouth,d);var ramp=mouth.rampAt(d);var host=mouth.hostAt(d);
                var outward=new Point3(host.rightX()*mouth.side(),0,host.rightZ()*mouth.side());
                int toward=RampMouths.dot(host.center().sub(ramp.center()),new Point3(ramp.rightX(),0,ramp.rightZ()))>0?1:-1;
                var inner=ramp.at(toward*(mouth.ramp().profile().width()/2-.2));
                double dy=ramp.center().y()-host.center().y();
                // Independently identify the old host stripe strictly inside the
                // ramp lane, outside its gore border, after the grades first part.
                if(Math.abs(dy)<=1e-5||Math.abs(dy)>.12||RampMouths.dot(point.sub(inner),outward)<.4)continue;
                check(!contains(actual,point),"A short old shoulder stripe survives inside the graded loop landing: "+label+" d="+d);
                inside++;removed++;
            }
            for(double d=mouth.nose()+3;d<=mouth.nose()+7;d+=.5){
                check(contains(actual,outline(mouth,d)),"The real exposed shoulder stripe after the fork was erased: "+label+" d="+d);
                outside++;retained++;
            }
            check(inside>=4&&outside>=8,"The nose regression did not inspect both the internal spur and real exposed continuation: "+label+" inside="+inside);mouths++;
        }
    }
    private static void gradedRampOutlines(){
        var style=InterchangeLayout.Style.CLOVER_INDIRECT;
        var roads=InterchangeLayout.place(style,new UUID(0,7),new Point3(0,0,0),.31,false,style.defaultLoops(),false,
                new InterchangeLayout.Options(6,CrossSection.RoadClass.HIGHWAY,InterchangeLayout.Divider.YELLOW,false)).roads();
        int inner=0,exposed=0;
        try(var index=new SpatialRoads()){
            index.installAll(roads);
            for(var mouth:RampMouths.layout(roads).mouths()){
                if(mouth.host().laneConnector())continue;
                var actual=new ArrayList<RoadEnvelope.Deck>();
                for(var piece:mouth.ramp().pieces()){
                    var id=piece.edge().id();var path=index.ribbon(id);
                    var mesh=new JunctionFaces(path,piece.edge().profile(),RoadPaint.strips(piece,piece.ribbon(),path),
                            index.laneMasks(id),index.mouthPaint(id),index.goreMasks(id));
                    for(var q:mesh.quads())if(q.layer()==JunctionFaces.Layer.PAINT)quad(actual,q.a(),q.b(),q.c(),q.d());
                }
                for(double d=3;d<mouth.nose()+10;d+=.25){
                    var ramp=mouth.rampAt(d);var host=mouth.hostAt(d);
                    int side=RampMouths.dot(host.center().sub(ramp.center()),new Point3(ramp.rightX(),0,ramp.rightZ()))>0?1:-1;
                    double half=mouth.ramp().profile().width()/2;
                    var line=ramp.at(side*(half-.2));
                    var edge=RampMouths.project(mouth.host().path(),ramp.at(side*half));
                    double offset=mouth.side()*edge.lateral()-host.widthScale()*mouth.host().profile().width()/2;
                    if(offset<-.05&&Math.abs(ramp.center().y()-host.center().y())<.12&&d<mouth.nose()){
                        check(!contains(actual,line),"covered ramp shoulder stripe remains at "+line);
                        inner++;
                    }
                    if(offset>.5&&d>mouth.nose()+3&&contains(actual,line))exposed++;
                }
            }
        }
        check(inner>3000&&exposed>=300,"expected both hidden and exposed loop stripe samples");
        System.out.println("Ramp outlines: "+inner+" hidden, "+exposed+" exposed");
    }
    public static int run(){
        checks=mouths=removed=retained=0;
        gradedRampOutlines();
        for(boolean mirror:new boolean[]{false,true})for(boolean left:new boolean[]{false,true})scene(mirror?.37:0,mirror,left);
        check(mouths==16,"All half-clover loop departures and arrivals must be inspected");
        System.out.println("Half-clover final nose paint: "+mouths+" mouths, "+removed+" internal stripe samples absent, "+retained+" exposed stripe samples retained, "+checks+" checks");
        return checks;
    }
    public static void main(String[] args){run();}
    private InterchangeNosePaintVerification(){}
}
