package com.sora.splineroads.graph;

import com.sora.splineroads.editor.SpatialRoads;
import java.util.*;

/** Inspect physical terminal paint and the current single-point diamond ground junction. */
public final class InterchangeSurfaceFeedbackVerification {
    private static int checks;
    private static void check(boolean valid,String why){checks++;if(!valid)throw new AssertionError(why);}
    private static double lateral(RoadRibbon.Station row,Point3 point){
        var delta=point.sub(row.center());
        return (delta.x()*row.rightX()+delta.z()*row.rightZ())/(row.rightX()*row.rightX()+row.rightZ()*row.rightZ());
    }
    private static boolean covered(List<RoadEnvelope.Deck> decks,Point3 point){
        return decks.stream().anyMatch(d->Double.isFinite(d.ray(point.add(new Point3(0,2,0)),new Point3(0,-1,0))));
    }
    private static void terminal(InterchangeLayout.Style style,int lanes,InterchangeLayout.Divider median,boolean mirror){
        var options=new InterchangeLayout.Options(lanes,CrossSection.RoadClass.HIGHWAY,median,false);
        var roads=InterchangeLayout.place(style,new UUID(0,92),new Point3(193,28,-174),.37,mirror,style.defaultLoops(),mirror,options).roads();
        int throats=0,transitions=0;
        for(var road:roads){
            var descriptor=InterchangeLayout.terminalTransition(road.edge());if(descriptor==null)continue;
            var path=road.ribbon();var strips=RoadPaint.strips(road,path,path);
            String label=style+"/"+lanes+"/"+median+"/"+mirror+"/"+road.edge().interchange().name();
            for(var strip:strips){
                double f=(descriptor.fraction(path.station(strip.a().length()))+descriptor.fraction(path.station(strip.b().length())))/2;
                if(f<1e-6)continue;
                double a=strip.a().at(strip.left()).distance(strip.a().at(strip.right()));
                double b=strip.b().at(strip.left()).distance(strip.b().at(strip.right()));
                check(a>.075&&b>.075,"terminal stripe crushed into a hairline: "+label);
                check(a<.25&&b<.25,"terminal stripe unexpectedly widened: "+label);
                transitions++;
            }
            for(boolean start:new boolean[]{true,false}){
                double d=start?0:path.length();var row=path.station(d);
                if(descriptor.fraction(row)<1-1e-7)continue;
                var ink=new ArrayList<Double>();
                for(var strip:strips){
                    var end=start?strip.a():strip.b();if(Math.abs(end.length()-d)>1e-7)continue;
                    check(strip.color()==RoadPaint.WHITE_COLOR,"terminal still has yellow paint at ramp mouth: "+label);
                    ink.add(lateral(row,end.at((strip.left()+strip.right())/2)));
                }
                ink.sort(Double::compare);
                check(ink.size()==4,"terminal must have exactly four ramp edge stripes, got "+ink+": "+label);
                for(double expected:new double[]{-5.3,-.7,.7,5.3})
                    check(ink.stream().anyMatch(v->Math.abs(v-expected)<1e-6),"terminal stripe misses real ramp edge "+expected+": "+label+" "+ink);
                throats++;
            }
        }
        check(throats>0&&transitions>10,"terminal transition was not exercised: "+style);
    }
    private static void spui(int lanes,boolean mirror){
        var options=new InterchangeLayout.Options(lanes,CrossSection.RoadClass.HIGHWAY,InterchangeLayout.Divider.YELLOW,false);
        var roads=InterchangeLayout.place(InterchangeLayout.Style.SPUI,new UUID(0,93),new Point3(182,15,-91),.31,mirror,5,false,options).roads();
        var index=new SpatialRoads();for(var road:roads)index.install(road);
        int filled=0;
        for(var hub:index.hubs()){
            var arms=roads.stream().filter(r->r.start().id().equals(hub.node().id())||r.end().id().equals(hub.node().id()))
                .map(r->RoadJunctions.Arm.at(r,hub.node())).sorted(Comparator.comparingDouble(a->Math.atan2(a.z(),a.x()))).toList();
            if(arms.size()!=4)continue;
            for(int i=0;i<arms.size();i++){
                var one=arms.get(i);var two=arms.get((i+1)%arms.size());
                var p=one.portal(hub.cuts().get(one.segment().edge().id())).at((one.starts()?1:-1)*one.nominalHalf());
                var q=two.portal(hub.cuts().get(two.segment().edge().id())).at((two.starts()?-1:1)*two.nominalHalf());
                for(double fraction:new double[]{.2,.5,.8}){
                    var point=p.mix(q,fraction).mix(hub.node().position(),.6);
                    check(covered(hub.deck(),point),"single-point diamond leaves a gap in its four-arm ground junction: "+lanes+"/"+mirror);
                }
                filled++;
            }
        }
        check(filled==4,"single-point diamond did not exercise its four ground junction corners: "+lanes+"/"+mirror+" filled="+filled+" hubs="+index.hubs().size());index.close();
    }
    public static int run(){
        checks=0;
        for(var style:List.of(InterchangeLayout.Style.TRUMPET,InterchangeLayout.Style.DIRECTIONAL_T,InterchangeLayout.Style.Y,InterchangeLayout.Style.DOUBLE_TRUMPET,InterchangeLayout.Style.DIRECTIONAL_FIVE))
            for(int lanes:new int[]{2,4,6,8})terminal(style,lanes,InterchangeLayout.Divider.YELLOW,lanes==8);
        for(var median:List.of(InterchangeLayout.Divider.GREEN,InterchangeLayout.Divider.BARRIER))terminal(InterchangeLayout.Style.DOUBLE_TRUMPET,6,median,true);
        for(int lanes:new int[]{2,6,8})for(boolean mirror:new boolean[]{false,true})spui(lanes,mirror);
        return checks;
    }
    public static void main(String[] args){System.out.println("Interchange surface feedback checks="+run());}
    private InterchangeSurfaceFeedbackVerification(){}
}
