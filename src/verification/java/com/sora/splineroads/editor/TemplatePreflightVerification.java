package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import com.sora.splineroads.graph.InterchangeLayout.*;
import java.util.*;

/** Compare private template indexes with the ordinary synchronous path.
 * Check ordered face lists, including repeated masks, not just counts. */
public final class TemplatePreflightVerification {
    private static int checks,sections;
    private static void check(boolean ok,String message){
        checks++;
        if(!ok)throw new AssertionError(message);
    }
    private static void compare(SpatialRoads expected,SpatialRoads preview,List<RoadGraph.Segment> roads){
        for(var road:roads){
            var id=road.edge().id();
            check(expected.ribbon(id).equals(preview.ribbon(id)),"path "+id);
            check(expected.laneMasks(id).equals(preview.laneMasks(id)),"lanes "+id);
            check(expected.mouthPaint(id).equals(preview.mouthPaint(id)),"mouth "+id);
            check(expected.goreMasks(id).equals(preview.goreMasks(id)),"gore "+id);
            check(expected.solid(id).equals(preview.solid(id)),"solid "+id);
            check(expected.slowCrossings(id).equals(preview.slowCrossings(id)),"crossing "+id);
            sections++;
        }
    }
    private static void exercise(Style style,boolean slow,boolean mirror){
        var options=new Options(6,CrossSection.RoadClass.ORDINARY,Divider.YELLOW,false,slow,slow);
        var roads=InterchangeLayout.place(style,new UUID(0,75),new Point3(0,-60,.008046812119815172),
                Math.toRadians(15),mirror,style.defaultLoops(),false,options).roads();
        try(var sync=new SpatialRoads();var preview=new SpatialRoads();var shadow=new SpatialRoads()){
            sync.installAll(roads);
            preview.installTemplatePreview(roads);
            compare(sync,preview,roads);
            shadow.beginTemplatePreview();
            shadow.installAll(roads);
            compare(sync,shadow,roads);
            // Mutate membership as a staged projection would, then restore it.
            var terminal=roads.stream().filter(s->s.start().socket()!=null||s.end().socket()!=null).findFirst();
            if(terminal.isPresent()){
                var road=terminal.orElseThrow();var id=road.edge().id();
                sync.applyAll(List.of(id),List.of());shadow.applyAll(List.of(id),List.of());
                compare(sync,shadow,roads.stream().filter(s->s!=road).toList());
                sync.install(road);shadow.install(road);
                compare(sync,shadow,roads);
            }
        }
        var cache=CycleUnderpass.PlanningGeometry.forInspection();
        var s=roads.get(0);var copy=new RoadGraph.Segment(s.start(),s.end(),s.edge());
        var path=cache.actual(s);
        check(path==cache.actual(copy),"wrapper reuse");
        var moved=s.end().moved(s.end().position().add(new Point3(0,1,0)));
        var next=new RoadGraph.Segment(s.start(),moved,s.edge());
        check(cache.actual(next).equals(next.ribbon())&&!cache.actual(next).equals(path),"same ID after node edit");
        check(cache.plain(next).equals(new CycleUnderpass.PlanningGeometry().plain(next)),"plain path after node edit");
        var changed=new RoadGraph.Segment(s.start(),s.end(),s.edge().withCycleSpans(
                List.of(new CycleUnderpass.Span("probe",-2,-1,0,1,2,3,1))));
        check(cache.actual(changed).equals(changed.ribbon()),"same ID after edge edit");
        check(cache.plain(changed).equals(new CycleUnderpass.PlanningGeometry().plain(changed)),"plain path after edge edit");
        check(cache.actual(s).equals(path),"undo");
        check(CycleUnderpass.PlanningGeometry.forInspection().actual(s)!=path,"new inspection retained old ribbon");
    }
    public static void main(String[] args){
        exercise(Style.DIRECTIONAL_T,false,false);
        exercise(Style.DIRECTIONAL_T,true,false);
        exercise(Style.DIAMOND,true,true);
        System.out.println("Template preflight equality checks="+checks+" sections="+sections);
    }
}
