package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import com.sora.splineroads.graph.InterchangeLayout.*;
import java.util.*;

/** Surveyed turbine, including the common stems on both sides of each main. */
public final class TurbineApproachVerification {
    private static final Point3 CENTER=new Point3(0,-60,0);
    private static Plan survey(int upper,int lower,boolean slow,double angle,Divider divider){
        var plan=InterchangeLayout.place(Style.TURBINE,new UUID(0,1011),CENTER,angle,false);
        var axes=new ArrayList<InterchangeEditor.Axis>();
        for(var port:plan.ports()){
            var delta=port.position().sub(CENTER);
            var direction=new Point3(delta.x(),0,delta.z()).mul(1/Math.hypot(delta.x(),delta.z()));
            var start=CENTER.add(new Point3(0,delta.y()>5?14:0,0));
            var profile=new Options(delta.y()>5?upper:lower,CrossSection.RoadClass.ORDINARY,divider,false,slow,slow).profile(false);
            var main=plan.roads().stream().filter(r->!r.edge().laneConnector()&&(r.start().equals(port)||r.end().equals(port))).findFirst().orElseThrow();
            var path=main.ribbon();var tip=path.station(main.start().equals(port)?0:path.length());
            axes.add(new InterchangeEditor.Axis(RoadRibbon.fromPoints(List.of(start,start.add(direction.mul(160)))),
                    profile,tip.widthScale()*main.edge().profile().width(),port.position()));
        }
        return InterchangeEditor.adapt(plan,CENTER,axes,false);
    }
    private static void geometry(Plan plan,boolean slow){
        int checked=0;
        for(var mouth:RampMouths.layout(plan.roads()).mouths()){
            var run=mouth.ramp();
            if(mouth.host().laneConnector()||!run.pieces().get(0).edge().interchange().name().startsWith("共用汇"))continue;
            checked++;
            var rows=run.path().stations();double half=run.profile().width()/2;
            for(double offset:new double[]{0,half,-half})for(int i=1;i<rows.size()-1;i++){
                var b=rows.get(i).at(offset);
                var v=b.sub(rows.get(i-1).at(offset));var w=rows.get(i+1).at(offset).sub(b);
                double angle=Math.atan2(v.x()*w.z()-w.x()*v.z(),v.x()*w.x()+v.z()*w.z());
                if(Math.abs(angle)>Math.toRadians(slow?3:4))throw new AssertionError("kink "+Math.toDegrees(angle)+" at "+b);
            }
            if(slow){
                var v=mouth.rampAt(60).center().sub(mouth.rampAt(0).center());
                var dir=RampMouths.tangent(mouth.hostAt(0));
                if(Math.abs(v.x()*dir.z()-v.z()*dir.x())>1e-5)throw new AssertionError("bent climb");
            }else{
                double width=2*half*mouth.rampAt(22).widthScale();
                if(width<4||2*half*mouth.rampAt(0).widthScale()>.26)throw new AssertionError("lost widening");
                var host=mouth.hostAt(0);double last=0;
                for(int d=0;d<run.path().length();d++){
                    var delta=mouth.rampAt(d).center().sub(host.center());
                    double lateral=mouth.side()*(delta.x()*host.rightX()+delta.z()*host.rightZ());
                    if(lateral+1e-5<last)throw new AssertionError("fold back at "+d);
                    last=lateral;
                }
            }
        }
        if(checked!=8)throw new AssertionError("mouths "+checked);
        if(slow&&InterchangeLandings.verify(plan.roads())<2.5-1e-6)throw new AssertionError("clearance");
    }
    private static void conflicts(Plan plan){
        var all=plan.roads().stream().map(SpatialRoads.Geometry::of).toList();
        var nodes=new HashMap<UUID,List<SpatialRoads.Geometry>>();
        for(var g:all)for(var n:List.of(g.segment().start(),g.segment().end()))nodes.computeIfAbsent(n.id(),id->new ArrayList<>()).add(g);
        var session=new SpatialRoads.ValidationSession(id->nodes.getOrDefault(id,List.of()),all);
        try(var index=new SpatialRoads()){
            for(var g:all){
                index.validate(g,Set.of(),SpatialRoads.REJECT,SpatialRoads.Geometry::decks,session);
                index.add(g);
            }
            for(double y:new double[]{-46,-43}){
                var crossing=FreeRampPlannerVerification.road(new Point3(5,y,-24),new Point3(5,y,24),
                        FreeRampPlannerVerification.profile(1,CrossSection.RoadClass.ORDINARY));
                try{index.validate(SpatialRoads.Geometry.of(crossing));}
                catch(RoadEnvelope.Conflict expected){continue;}
                throw new AssertionError("accepted independent crossing at "+y);
            }
        }
    }
    public static void main(String[] args){
        var mixed=survey(6,4,false,0,Divider.YELLOW);
        var rotated=survey(6,6,false,.53,Divider.GREEN);
        var slow=survey(4,4,true,0,Divider.YELLOW);
        geometry(mixed,false);geometry(rotated,false);geometry(slow,true);
        conflicts(mixed);conflicts(rotated);conflicts(slow);
        System.out.println("TurbineApproachVerification passed");
    }
}
