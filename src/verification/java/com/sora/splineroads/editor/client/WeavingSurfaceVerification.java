package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.SpatialRoads;
import com.sora.splineroads.graph.*;
import java.util.*;

/** Seek the actual clipped mesh and fixture contacts after either chunk arrival order. */
public final class WeavingSurfaceVerification {
    private static boolean hitPoint(Point3 p,Point3 a,Point3 b,Point3 c){
        return Double.isFinite(new RoadEnvelope.Deck(a,b,c,0,-1).ray(p,new Point3(0,-1,0)));
    }
    private static boolean visibleAt(SpatialRoads index,RoadGraph.Segment road,JunctionFaces.Layer layer,double x,double z){
        var id=road.edge().id();var path=index.ribbon(id);var p=new Point3(x,path.station(0).center().y()+3,z);
        var mesh=new JunctionSurface(path,road.edge().profile(),RoadPaint.strips(road,path,path),index.laneMasks(id),index.mouthPaint(id),index.goreMasks(id));
        return mesh.quads.stream().anyMatch(q->q.layer()==layer&&(hitPoint(p,q.a(),q.b(),q.c())||hitPoint(p,q.a(),q.c(),q.d())));
    }
    private static boolean rail(SpatialRoads index,RoadGraph.Segment road,double z){
        var head=new Point3(32.25,road.ribbon().station(0).center().y()+2,z);
        return index.fixtures(road.edge().id()).stream().filter(part->part.solid()&&part.height()>.09)
            .flatMap(part->part.collision().stream()).anyMatch(face->face.ray(head,new Point3(0,-1,0))<1.98);
    }
    public static int run(){
        var plan=InterchangeLayout.place(InterchangeLayout.Style.CLOVERLEAF,new UUID(0,1),new Point3(0,0,0),0,false);
        var at=plan.roads().stream().filter(r->r.start().position().x()<32.25&&r.end().position().x()>32.25).toList();
        var main=at.stream().filter(r->r.edge().interchange().name().equals("主路 1")).findFirst().orElseThrow();
        var lane=at.stream().filter(r->r.edge().interchange().name().equals("连续集散道 0")).findFirst().orElseThrow();
        var band=JunctionFaces.Layer.BAND;var ink=JunctionFaces.Layer.PAINT;
        double divider=RampMouths.motorEdge(main.edge().profile(),1);
        var mainRow=RampMouths.project(main.ribbon(),new Point3(32.25,0,0)).station();
        var laneRow=RampMouths.project(lane.ribbon(),new Point3(32.25,0,0)).station();
        double sharedZ=mainRow.at(divider+1).z();
        double innerPaint=laneRow.at(-lane.edge().profile().width()/2+.2).z();
        double mainRail=mainRow.at(main.edge().profile().width()/2-.15).z();
        double laneRail=laneRow.at(lane.edge().profile().width()/2-.15).z();
        for(var order:List.of(List.of(main,lane),List.of(lane,main))){
            var index=new SpatialRoads();for(var road:order)index.install(road);
            if(visibleAt(index,main,band,32.25,sharedZ)||!visibleAt(index,lane,band,32.25,sharedZ)||
                !visibleAt(index,lane,ink,32.25,innerPaint)||visibleAt(index,lane,ink,35.25,innerPaint)||
                rail(index,main,mainRail)||!rail(index,lane,laneRail))throw new AssertionError("weaving pavement, paint or rail depends on chunk order");
            index.remove(lane.edge().id());
            if(!visibleAt(index,main,band,32.25,sharedZ)||!rail(index,main,mainRail))throw new AssertionError("removing the weaving lane left a hole");
        }
        return 2;
    }
    private WeavingSurfaceVerification(){}
}
