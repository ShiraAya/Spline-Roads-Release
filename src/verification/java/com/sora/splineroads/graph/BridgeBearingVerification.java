package com.sora.splineroads.graph;

import java.util.*;

/** Run the bearing contact calculation against every generated interchange alignment. */
public final class BridgeBearingVerification {
    public static int run(){
        int checked=0;
        for(var style:InterchangeLayout.Style.values())for(boolean mirror:new boolean[]{false,true}){
            var plan=InterchangeLayout.place(style,new UUID(0,1),new Point3(107,64,-83),mirror?.37:0,mirror);
            for(var road:plan.roads()){
                if(road.edge().interchange().junctionFill())continue;
                var path=road.ribbon();var profile=road.edge().profile();
                var decks=RoadEnvelope.decks(path,profile,0);
                double lift=profile.bands().stream().mapToDouble(CrossSection.Band::height).min().orElse(0);
                double phase=road.edge().paintPhase(),first=12+24*Math.ceil((phase-12-1e-7)/24)-phase;
                for(double meter=Math.max(0,first);meter<path.length()-1e-7;meter+=24){
                    var row=path.station(meter);double width=profile.width()*row.widthScale();
                    if(width<2.4)continue;
                    boolean single=width<6;double reach=Math.min(width/2,Math.max(1.4,width*.39));
                    double height=BridgePiers.bearingHeight(path,decks,meter,reach,single,false,0,row.center().y()+lift-.35);
                    var pier=new BridgePiers.Pier(meter,new Point3(row.center().x(),height,row.center().z()),height-4,
                            row.rightX(),row.rightZ(),reach,single);
                    for(var part:pier.parts())for(var face:part.collision())for(var deck:decks)
                        if(RoadEnvelope.check(face.asPier(),deck)!=null)
                            throw new AssertionError("bearing penetrates its own deck: "+style+" "+road.edge().interchange().name()+" "+meter);
                    if(height>row.center().y()+lift-.35||height<row.center().y()+lift-1.5)
                        throw new AssertionError("bearing no longer meets the local underside: "+style+" "+meter);
                    checked++;
                }
            }
        }
        if(checked<1000)throw new AssertionError("template bearing coverage unexpectedly small: "+checked);
        return checked;
    }
    public static void main(String[] args){System.out.println("Bridge bearing checks: "+run());}
    private BridgeBearingVerification(){}
}
