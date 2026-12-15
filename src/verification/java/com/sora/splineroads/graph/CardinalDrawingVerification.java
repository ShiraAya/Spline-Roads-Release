package com.sora.splineroads.graph;

import java.util.*;

/** World-axis constraints, independent height and compatible graph snapping. */
public final class CardinalDrawingVerification {
    private static int checks;
    private static void check(boolean value,String message){if(!value)throw new AssertionError(message);checks++;}
    private static void point(Point3 actual,Point3 expected,String message){check(actual.equals(expected),message+": "+actual);}
    public static int run(){
        checks=0;var start=new Point3(-135.125,63,-1413.75);
        var cases=List.of(
            new Point3(-35.125,72,-1400.25),new Point3(-235.125,54,-1420.25),
            new Point3(-122.875,72,-1313.75),new Point3(-141.875,54,-1513.75));
        var expected=List.of(
            new Point3(-35.125,72,-1413.75),new Point3(-235.125,54,-1413.75),
            new Point3(-135.125,72,-1313.75),new Point3(-135.125,54,-1513.75));
        for(int i=0;i<cases.size();i++){
            var end=RoadSnapping.cardinal(cases.get(i),start);point(end,expected.get(i),"Four-direction world projection");
            check(RoadSnapping.cardinal(end,start)==end,"An unchanged projected point should remain stable");
            var curve=RoadCurve.line(start,end);
            for(int n=0;n<=10;n++){
                var sample=curve.at(n/10.0);
                check(i<2?sample.z()==start.z():sample.x()==start.x(),"Authored curve leaves the exact cardinal axis");
            }
            check(end.y()==cases.get(i).y(),"Cardinal lock changed an independently chosen height");
        }
        point(RoadSnapping.cardinal(new Point3(-125.125,81,-1403.75),start),new Point3(-125.125,81,-1413.75),"Diagonal ties choose X deterministically");
        var vertical=new Point3(start.x(),90,start.z());
        check(RoadSnapping.cardinal(vertical,start)==vertical,"Height-only motion changed horizontal position");
        check(RoadSnapping.cardinal(cases.get(0),null)==cases.get(0),"First endpoint should not be constrained");
        check(RoadSnapping.cardinal(null,start)==null,"No pointer target must stay absent");
        var all=EnumSet.allOf(RoadSnapping.Mode.class);
        var reference=new RoadSnapping.Hit(start,new Point3(3,.5,4),UUID.randomUUID(),RoadSnapping.Mode.NODE,0);
        var constrained=RoadSnapping.constrain(new Point3(24,90,8),new Point3(0,64,0),reference,all,30,1,true);
        point(constrained,new Point3(24,66.4,0),"Cardinal priority over relative angle and parallel constraints, projected grade");
        point(RoadSnapping.constrain(new Point3(24,90,8),new Point3(0,64,0),reference,Set.of(RoadSnapping.Mode.PARALLEL),30,1,true),
            new Point3(24,90,0),"Cardinal drawing preserves height without grade snapping");
        point(RoadSnapping.constrain(new Point3(-12.7,81,-5.2),new Point3(-.25,63,-.75),null,Set.of(RoadSnapping.Mode.GRID),15,2,true),
            new Point3(-12,81,-.75),"Grid snapping must not move the fixed-axis anchor");
        var east=expected.get(0);
        check(RoadSnapping.cardinalHit(new Point3(east.x()+1,east.y(),start.z()),start,east),"An on-axis node may connect");
        check(!RoadSnapping.cardinalHit(new Point3(east.x(),east.y(),start.z()+.1),start,east),"An off-axis node must not carry its identity into the server draft");
        check(!RoadSnapping.cardinalHit(new Point3(east.x(),east.y(),Math.nextUp(start.z())),start,east),"A nearly aligned node cannot silently bend an exact axis");
        var south=expected.get(2);
        check(RoadSnapping.cardinalHit(new Point3(start.x(),south.y(),south.z()+1),start,south),"A north/south on-axis snap may connect");
        check(!RoadSnapping.cardinalHit(east,start,south),"An alternate-axis snap cannot replace the chosen heading");
        for(double z:new double[]{-1430,-1420,-1413.75,-1401,-1390})
            point(RoadSnapping.cardinal(new Point3(east.x(),east.y(),z),start),east,"Perpendicular cursor jitter should leave the effective endpoint unchanged");
        var free=RoadSnapping.constrain(new Point3(4,8,1),new Point3(0,0,0),null,Set.of(RoadSnapping.Mode.ANGLE),90,1);
        check(Math.abs(free.x()-Math.sqrt(17))<1e-10&&Math.abs(free.z())<1e-10&&free.y()==8,"Existing angle snapping changed while cardinal mode is off");
        return checks;
    }
    public static void main(String[] args){System.out.println("CardinalDrawingVerification: "+run()+" checks passed");}
    private CardinalDrawingVerification(){}
}
