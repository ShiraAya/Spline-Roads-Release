package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.lang.reflect.Method;
import java.util.*;

/** Refreshing an installed sloping mouth must not blend its derived height again. */
public final class Fix16MouthRefreshVerification {
    private static int checks;
    private static long sequence;
    private static void check(boolean ok,String why){checks++;if(!ok)throw new AssertionError(why);}
    private static UUID id(){return new UUID(1626,++sequence);}
    private static CrossSection profile(String id){return StandardSections.ALL.stream().map(StandardSections.Preset::section)
            .filter(p->p.id().equals(id)).findFirst().orElseThrow().withLighting(StreetLights.Config.OFF);}
    private static RoadGraph.Segment road(Point3 a,Point3 b,CrossSection profile){
        var start=new RoadGraph.Node(id(),a);var end=new RoadGraph.Node(id(),b);var curve=RoadCurve.line(a,b);
        return new RoadGraph.Segment(start,end,new RoadGraph.Edge(id(),new UUID(0,1626),start.id(),end.id(),curve.out(),curve.in(),profile,5,RoadGraph.Structure.GROUND));
    }
    private static LaneJunctions.Target target(RoadGraph.Segment road,double fraction){
        var lanes=LaneTapers.lanes(road.edge().profile()).stream().filter(l->l.flow()==CrossSection.Flow.FORWARD).toList();
        return new LaneJunctions.Target(road,lanes.get(lanes.size()-1),fraction,0,0);
    }
    private static Point3 at(LaneJunctions.Target target){return target.host().ribbon().station(target.host().ribbon().length()*target.parameter()).at(target.lane().center());}
    private static void same(RoadRibbon before,RoadRibbon after,String why){
        check(before.stations().size()==after.stations().size(),why+" keeps sampled stations");
        for(var row:before.stations()){
            var actual=after.station(row.length());
            check(Math.abs(row.center().y()-actual.center().y())<1e-10,why+" keeps height at "+row.center());
            check(Math.abs(row.crossGrade()-actual.crossGrade())<1e-10,why+" keeps transverse grade");
            check(Math.abs(row.center().x()-actual.center().x())<1e-10&&Math.abs(row.center().z()-actual.center().z())<1e-10,
                    why+" keeps horizontal plan");
            check(Math.abs(row.rightX()-actual.rightX())<1e-10&&Math.abs(row.rightZ()-actual.rightZ())<1e-10,
                    why+" keeps joined end frame");
            check(row.widthScale()==actual.widthScale()&&Objects.equals(row.widening(),actual.widening()),why+" keeps section width");
        }
        check(before.cycleSpans().equals(after.cycleSpans())&&before.curbRamps().equals(after.curbRamps())
                &&before.plainPavement().equals(after.plainPavement())&&before.crossingPaintGaps().equals(after.crossingPaintGaps())
                &&before.branchSideAtStart()==after.branchSideAtStart()&&before.branchSideAtEnd()==after.branchSideAtEnd(),why+" keeps surface metadata");
    }
    private static void fixture(double rise,boolean tangentEdit,Method refresh,Method recompute) throws ReflectiveOperationException {
        var base=new Point3(0,64,0);var hostProfile=profile("r2_shoulder");
        var first=RoadJunctions.workSections(road(base.add(new Point3(-336,0,0)),base.add(new Point3(-16,rise,0)),hostProfile),64,true);
        var last=RoadJunctions.workSections(road(base.add(new Point3(0,rise,16)),base.add(new Point3(0,rise,336)),hostProfile),64,true);
        var hosts=new ArrayList<>(first);hosts.addAll(last);var from=target(first.get(2),.45);var to=target(last.get(2),.55);
        var options=RampOptions.DEFAULT;var draft=RampSections.moveEndpoints(road(at(from),at(to),profile("r1")),from,to,options);
        RampRouting.ClearanceSurvey free=(p,r,y)->new RampRouting.Clearance(-64,320,Double.NEGATIVE_INFINITY,true,List.of());
        var route=RampRouting.fitClearance(draft,from,to,List.of(),options,free,hosts).segments();
        var data=new LinkedHashMap<UUID,RoadGraph.Segment>();for(var host:hosts)data.put(host.edge().id(),host);
        var a=new LaneJunctions.Choice(from.host().edge().id(),from.lane().id(),0,0);
        var b=new LaneJunctions.Choice(to.host().edge().id(),to.lane().id(),0,0);
        for(int i=0;i<route.size();i++){
            var edit=RoadJunctions.connect(route.get(i),data.values(),i==0,i+1==route.size(),a,b,false,options,route);
            for(var old:edit.before())data.remove(old.edge().id());for(var next:edit.after())data.put(next.edge().id(),next);
        }
        if(tangentEdit){
            // A temporary control-handle edit creates real joined-frame cache entries.
            // This exercises deterministic preview refresh; the unedited fixture below
            // separately checks the complete buildable road and installed mouth.
            var selected=route.stream().filter(r->r.start().position().z()<12&&r.end().position().z()>12).findFirst().orElseThrow();
            selected=data.get(selected.edge().id());var offset=selected.edge().out().sub(selected.start().position());double angle=.015;
            var moved=selected.start().position().add(new Point3(offset.x()*Math.cos(angle)-offset.z()*Math.sin(angle),offset.y(),
                    offset.x()*Math.sin(angle)+offset.z()*Math.cos(angle)));
            data.put(selected.edge().id(),selected.reshaped(selected.start(),selected.end(),moved,selected.edge().in()));
        }
        try(var index=new SpatialRoads()){
            index.installAll(data.values());
            var branch=data.values().stream().filter(r->r.edge().alignment().equals(draft.edge().alignment())).toList();
            var original=new LinkedHashMap<UUID,RoadRibbon>();for(var part:branch)original.put(part.edge().id(),index.ribbon(part.edge().id()));
            var field=SpatialRoads.class.getDeclaredField("trimmed");field.setAccessible(true);
            if(tangentEdit)check(((Map<?,?>)field.get(index)).keySet().stream().anyMatch(original::containsKey),"edited tangent actually exercises the joined ribbon cache");
            else {
                for(var part:data.values())index.validate(index.get(part.edge().id()),Set.of(part.edge().id()));
                check(true,"unedited sloping route has valid installed pavement");
            }
            double derived=0,cross=0;
            for(var part:branch)for(var row:index.ribbon(part.edge().id()).stations()){
                derived=Math.max(derived,Math.abs(row.center().y()-part.ribbon().station(row.length()).center().y()));
                cross=Math.max(cross,Math.abs(row.crossGrade()));
            }
            check(derived>.01&&cross>1e-4,"fixture retains actual sloping mouth conformation");
            for(int repeat=0;repeat<5;repeat++){
                for(var part:branch)refresh.invoke(index,part.edge().id());
                for(var part:branch)same(original.get(part.edge().id()),index.ribbon(part.edge().id()),"refresh "+repeat+" rise "+rise);
            }
            // Force recomputation from the unchanged stored geometry while retaining
            // the joined ribbon. This exercises the derived-Y reset even when the
            // normal refresh is already an exact no-op.
            if(tangentEdit)for(int repeat=0;repeat<5;repeat++){
                for(var part:branch)recompute.invoke(index,SpatialRoads.Geometry.of(part));
                for(var part:branch)same(original.get(part.edge().id()),index.ribbon(part.edge().id()),"raw recomputation "+repeat+" rise "+rise);
            }
        }
    }
    public static int run(){
        checks=0;sequence=0;
        try{
            var refresh=SpatialRoads.class.getDeclaredMethod("refreshLaneDeck",UUID.class);refresh.setAccessible(true);
            var recompute=SpatialRoads.class.getDeclaredMethod("mouthSurface",SpatialRoads.Geometry.class);recompute.setAccessible(true);
            for(double rise:new double[]{6.4,32}){fixture(rise,true,refresh,recompute);fixture(rise,false,refresh,recompute);}
        }catch(ReflectiveOperationException ex){throw new AssertionError("mouth refresh invocation failed",ex);}
        System.out.println("Fix16 mouth refresh checks: "+checks);return checks;
    }
    public static void main(String[] args){run();}
    private Fix16MouthRefreshVerification(){}
}
