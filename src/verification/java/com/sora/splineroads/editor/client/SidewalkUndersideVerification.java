package com.sora.splineroads.editor.client;

import com.sora.splineroads.graph.*;
import java.util.*;

/** Geometry regressions for the open strip visible when looking up below a raised footway. */
public final class SidewalkUndersideVerification {
    private static int checks;
    private static void require(boolean ok,String note){if(!ok)throw new AssertionError(note);checks++;}
    private static double normalY(Point3 a,Point3 b,Point3 c){
        return (b.z()-a.z())*(c.x()-a.x())-(b.x()-a.x())*(c.z()-a.z());
    }
    private static double area(JunctionFaces.Quad q){
        return (Math.abs(normalY(q.a(),q.b(),q.c()))+Math.abs(normalY(q.a(),q.c(),q.d())))/2;
    }
    private static Point3 centroid(JunctionFaces.Quad q){return q.a().add(q.b()).add(q.c()).add(q.d()).mul(.25);}
    private static double undersideAt(JunctionFaces.Quad q,Point3 p){
        var source=new Point3(p.x(),-1000,p.z());var up=new Point3(0,1,0);
        double first=new RoadEnvelope.Deck(q.a(),q.b(),q.c(),0,0).ray(source,up);
        double second=new RoadEnvelope.Deck(q.a(),q.c(),q.d(),0,0).ray(source,up);
        return Math.min(first,second)-1000+q.lift();
    }
    private static void verify(double height,double grade,boolean reversed,boolean clipped,boolean landing){
        var walk=new CrossSection.Band("walk",CrossSection.Kind.WALK,CrossSection.Flow.NONE,3,height,"minecraft:stone_bricks");
        var motor=new CrossSection.Band("motor",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4,0,"splineroads:road/asphalt");
        var profile=new CrossSection("underside",1,List.of(walk,motor));
        var from=new Point3(0,64,0);var to=new Point3(24,64+grade,6);
        var path=RoadRibbon.of(RoadCurve.line(reversed?to:from,reversed?from:to));
        if(landing&&height>0)path=path.withCrossingRange(profile,8,11,x->x<-.5);
        var masks=new HashMap<Integer,List<RoadEnvelope.Deck>>();
        if(clipped){
            // Clip out half the footway at a joining road, using its actual tilted top plane.
            var start=path.band(path.stations().get(0),-2);
            var finish=path.band(path.stations().get(path.stations().size()-1),-2);
            var lift=new Point3(0,height,0);
            var a=start.at(-3.5).add(lift);var b=start.at(-2).add(lift);
            var c=finish.at(-2).add(lift);var d=finish.at(-3.5).add(lift);
            var cut=List.of(new RoadEnvelope.Deck(a,b,c,0,0),new RoadEnvelope.Deck(a,c,d,0,0));
            for(int i=1;i<path.stations().size();i++)masks.put(i,cut);
        }
        var mesh=new JunctionSurface(path,profile,List.of(),masks,List.of());
        var tops=mesh.quads.stream().filter(q->q.layer()==JunctionFaces.Layer.BAND).toList();
        var bottoms=mesh.quads.stream().filter(q->q.layer()==JunctionFaces.Layer.WALL
                &&normalY(q.a(),q.b(),q.c())<-1e-10).toList();
        require(!bottoms.isEmpty(),"A raised footway must have downward-facing geometry");
        require(Math.abs(tops.stream().mapToDouble(SidewalkUndersideVerification::area).sum()
                -bottoms.stream().mapToDouble(SidewalkUndersideVerification::area).sum())<1e-6,
                "Clipped pavement and underside must cover the same footprint");
        for(var top:tops){
            var at=centroid(top);
            double bottom=bottoms.stream().mapToDouble(q->undersideAt(q,at)).filter(Double::isFinite).max().orElseThrow();
            double roadBase=64+grade*(at.x()*24+at.z()*6)/(24*24+6*6);
            double expected=(top.material().equals(walk.material())?Math.min(roadBase,at.y()):at.y())-RoadEnvelope.THICKNESS+.008;
            require(Math.abs(expected-bottom)<1e-6,
                    "Walk soffit must meet the wall foot on slopes, landings and reversed roads");
        }
        require(bottoms.stream().allMatch(q->q.material().equals("minecraft:smooth_stone")),
                "Underside retains a structural concrete texture");
    }
    public static int run(){
        checks=0;
        for(double height:new double[]{0,.5,1.5,-.25})for(double grade:new double[]{0,4,-4})for(boolean reverse:new boolean[]{false,true}){
            verify(height,grade,reverse,false,false);
            verify(height,grade,reverse,true,false);
        }
        verify(.5,2,false,false,true);
        verify(.5,2,true,false,true);
        return checks;
    }
    public static void main(String[] args){System.out.println("Sidewalk underside: "+run()+" checks passed");}
    private SidewalkUndersideVerification(){}
}
