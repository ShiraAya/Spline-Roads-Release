package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.SpatialRoads;
import com.sora.splineroads.graph.*;
import java.util.*;

/** Inspect emitted road and fixture faces, not just the single-lane profile settings. */
public final class SharedRampSurfaceVerification {
    private static int checks;
    private static void check(boolean value,String why){checks++;if(!value)throw new AssertionError(why);}
    private static boolean contains(RoadEnvelope.Deck f,Point3 p){
        var a=f.a();var b=f.b();var c=f.c();
        double det=(b.x()-a.x())*(c.z()-a.z())-(b.z()-a.z())*(c.x()-a.x());if(Math.abs(det)<1e-10)return false;
        double v=((p.x()-a.x())*(c.z()-a.z())-(p.z()-a.z())*(c.x()-a.x()))/det;
        double w=((b.x()-a.x())*(p.z()-a.z())-(b.z()-a.z())*(p.x()-a.x()))/det;
        return v>=-1e-7&&w>=-1e-7&&v+w<=1.0000001&&Math.abs(a.y()+v*(b.y()-a.y())+w*(c.y()-a.y())-p.y())<.2;
    }
    private static boolean contains(List<RoadEnvelope.Deck> paint,Point3 p){return paint.stream().anyMatch(f->contains(f,p));}
    private static Point3 oldGuide(RampMouths.Mouth m,double d){
        var row=m.hostAt(d);double edge=RampMouths.motorEdge(m.host().profile(),m.side());
        if(Math.abs(edge)>m.host().profile().width()/2-.15)edge-=m.side()*.15;return row.at(edge);
    }
    private static Point3 edge(RampMouths.Alignment alignment,RoadRibbon.Station row,int side){
        var line=RoadPaint.lines(alignment.profile()).stream().filter(l->l.key().startsWith("outer:")&&l.x()*side>0).findFirst().orElseThrow();
        return row.at(line.x());
    }
    private static void shared(InterchangeLayout.Style style,boolean mirror,boolean left){
        var roads=InterchangeLayout.place(style,new UUID(0,81),new Point3(143,20,-97),.37,mirror,style.defaultLoops(),left,InterchangeLayout.Options.DEFAULT).roads();
        var geometry=RampMouths.layout(roads);
        for(boolean start:new boolean[]{true,false}){
            var mouth=geometry.mouths().stream().filter(m->m.host().profile().roadClass().connector()&&m.start()==start&&m.opening()==0).findFirst().orElseThrow();
            var pair=new ArrayList<>(mouth.host().pieces());pair.addAll(mouth.ramp().pieces());
            var index=new SpatialRoads();for(var r:pair)index.install(r);
            var paint=new ArrayList<RoadEnvelope.Deck>();
            for(var road:pair){
                var id=road.edge().id();var path=index.ribbon(id);
                var mesh=new JunctionSurface(path,road.edge().profile(),RoadPaint.strips(road,path,path),index.laneMasks(id),index.mouthPaint(id),index.goreMasks(id));
                for(var q:mesh.quads)if(q.layer()==JunctionFaces.Layer.PAINT){
                    paint.add(new RoadEnvelope.Deck(q.a(),q.b(),q.c(),0,-1));paint.add(new RoadEnvelope.Deck(q.a(),q.c(),q.d(),0,-1));
                }
                for(var part:index.fixtures(id))if(part.surface()==RoadFixtures.Surface.ROAD_MARKING){
                    var p=part.top();paint.add(new RoadEnvelope.Deck(p.get(0),p.get(1),p.get(2),0,-1));
                }
            }
            String label=style+", mirror="+mirror+", left="+left+", start="+start;
            // Both the former dashed approach and its solid continuation are inspected.
            for(double d=6.75;d<mouth.nose()-2;d+=3)
                check(!contains(paint,oldGuide(mouth,d)),"shared single-lane stem has an internal guide at "+d+" m: "+label);
            for(double d=Math.max(1,mouth.nose()-6);d<mouth.nose()-.5;d+=1){
                var h=mouth.hostAt(d);var r=mouth.rampAt(d);var delta=h.center().sub(r.center());
                int inner=delta.x()*r.rightX()+delta.z()*r.rightZ()>0?1:-1;
                check(!contains(paint,edge(mouth.host(),h,mouth.side())),"white host tip remains before median nose: "+label+", d="+d);
                check(!contains(paint,edge(mouth.ramp(),r,inner)),"white branch tip remains before median nose: "+label+", d="+d);
            }
            int exteriorSamples=0;
            for(double d=mouth.nose()*.5;d<mouth.nose();d+=5){
                var h=mouth.hostAt(d);var r=mouth.rampAt(d);var delta=h.center().sub(r.center());
                int outer=delta.x()*r.rightX()+delta.z()*r.rightZ()>0?-1:1;
                check(contains(paint,edge(mouth.host(),h,-mouth.side())),"shared stem lost the host's exposed outside edge: "+label);
                check(contains(paint,edge(mouth.ramp(),r,outer)),"shared stem lost the branch's exposed outside edge: "+label);exteriorSamples++;
            }
            check(exteriorSamples>=4,"no outer-edge span inspected: "+label);
            index.close();
        }
    }
    public static int run(){
        checks=0;
        for(boolean mirror:new boolean[]{false,true})for(boolean left:new boolean[]{false,true})shared(InterchangeLayout.Style.TURBINE,mirror,left);
        shared(InterchangeLayout.Style.STACK,true,false);
        return checks;
    }
    public static void main(String[] args){System.out.println("shared-ramp surface checks="+run());}
    private SharedRampSurfaceVerification(){}
}
