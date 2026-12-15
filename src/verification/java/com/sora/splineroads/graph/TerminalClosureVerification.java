package com.sora.splineroads.graph;

import java.util.*;

/** Verify the emitted paint, not just the width of the two-lane terminal. */
public final class TerminalClosureVerification {
    private static int checks;
    private static void check(boolean value,String message){checks++;if(!value)throw new AssertionError(message);}
    private static double offset(RoadRibbon.Station row,Point3 point){
        var v=point.sub(row.center());return (v.x()*row.rightX()+v.z()*row.rightZ())/(row.rightX()*row.rightX()+row.rightZ()*row.rightZ());
    }
    private static boolean contains(RoadPaint.Strip strip,Point3 point){
        var a=strip.a().at(strip.left());var b=strip.a().at(strip.right());
        var c=strip.b().at(strip.right());var d=strip.b().at(strip.left());
        for(var face:List.of(new RoadEnvelope.Deck(a,b,c,0,0),new RoadEnvelope.Deck(a,c,d,0,0))){
            double hit=face.ray(point.add(new Point3(0,.1,0)),new Point3(0,-1,0));
            if(Double.isFinite(hit)&&hit<.2)return true;
        }
        return false;
    }
    private static void scene(InterchangeLayout.Style style,int lanes,InterchangeLayout.Divider divider,boolean mirror){
        var roads=InterchangeLayout.place(style,new UUID(0,202),new Point3(145,23,-142),.43,mirror,style.defaultLoops(),mirror,
            new InterchangeLayout.Options(lanes,CrossSection.RoadClass.HIGHWAY,divider,false)).roads();
        int boundaries=0,hatches=0,closedChecks=0,hatchSides=0;
        for(var road:roads){
            var transition=InterchangeLayout.terminalTransition(road.edge());if(transition==null)continue;
            var path=road.ribbon();var strips=RoadPaint.strips(road,path,path);var lanesHere=LaneTapers.lanes(road.edge().profile());
            String label=style+"/"+lanes+"/"+divider+"/"+mirror+"/"+road.edge().interchange().name();
            for(double d=.37;d<path.length();d+=.83){
                var row=path.station(d);double f=transition.fraction(row);if(f<.46||f>.78)continue;
                for(int side:new int[]{-1,1}){
                    var inner=lanesHere.stream().filter(l->l.center()*side>0).min(Comparator.comparingDouble(l->l.center()*side)).orElseThrow();
                    // At the latter part of the taper exactly the innermost lane remains open.
                    var boundary=row.at(inner.center()+side*inner.width()/2);
                    check(strips.stream().anyMatch(s->contains(s,boundary)),"missing continuous lane-closure boundary: "+label+" at "+d+" side "+side);
                    boundaries++;
                }
            }
            for(var strip:strips){
                double d=(strip.a().length()+strip.b().length())/2;var row=path.station(d);double f=transition.fraction(row);
                if(f<.46||f>.78)continue;
                var first=strip.a().at((strip.left()+strip.right())/2);var last=strip.b().at((strip.left()+strip.right())/2);
                var delta=last.sub(first);double span=Math.hypot(delta.x(),delta.z());if(span<.1)continue;
                double along=Math.abs(RampMouths.dot(delta,RampMouths.tangent(row)))/span;
                double x=offset(row,first.mix(last,.5));int side=x<0?-1:1;
                var local=lanesHere.stream().filter(l->l.center()*side>0).sorted(Comparator.comparingDouble(l->l.center()*side)).toList();
                var inner=local.get(0);var outer=local.get(local.size()-1);
                double kept=Math.abs(offset(row,row.at(inner.center()+side*inner.width()/2)));
                double motor=Math.abs(offset(row,row.at(outer.center()+side*outer.width()/2)));
                if(Math.abs(x)>kept+.25&&Math.abs(x)<motor-.25){
                    check(along<.985,"old longitudinal lane divider remains in closed outer lanes: "+label+" at "+d+", lateral "+x);
                    closedChecks++;if(along<.97){hatches++;hatchSides|=side<0?1:2;}
                }
            }
        }
        check(boundaries>=8,"did not inspect the continuous closure on both carriageways: "+style);
        check(closedChecks>=2&&hatches>=2&&hatchSides==3,"outer lane closure has no real diagonal hatching: "+style+"/"+lanes+" boundaries="+boundaries+" closed="+closedChecks+" hatches="+hatches);
    }
    public static int run(){
        checks=0;
        for(var style:List.of(InterchangeLayout.Style.TRUMPET,InterchangeLayout.Style.DOUBLE_TRUMPET,InterchangeLayout.Style.DIRECTIONAL_FIVE))
            for(int lanes:new int[]{4,6,8})scene(style,lanes,InterchangeLayout.Divider.YELLOW,lanes==8);
        for(var divider:List.of(InterchangeLayout.Divider.GREEN,InterchangeLayout.Divider.BARRIER))scene(InterchangeLayout.Style.DOUBLE_TRUMPET,6,divider,true);
        return checks;
    }
    public static void main(String[] args){System.out.println("Terminal closure checks="+run());}
    private TerminalClosureVerification(){}
}
