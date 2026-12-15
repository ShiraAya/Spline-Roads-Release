package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.SpatialRoads;
import com.sora.splineroads.graph.*;
import java.util.*;

/** Exercise actual socket surfaces, separate closed paint masks, and chunk-driven cache invalidation. */
public final class NativeRampSurfaceVerification {
    private static int checks;
    private static void check(boolean value,String why){checks++;if(!value)throw new AssertionError(why);}
    private static RoadGraph.Segment straight(RoadGraph.Node a,RoadGraph.Node b,CrossSection profile,UUID alignment){
        var c=RoadCurve.line(a.position(),b.position());
        return new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),new UUID(0,49),a.id(),b.id(),c.out(),c.in(),profile,5).withAlignment(alignment));
    }
    private static double area(Point3 a,Point3 b,Point3 c){return Math.abs((b.x()-a.x())*(c.z()-a.z())-(b.z()-a.z())*(c.x()-a.x()))/2;}
    private static double area(JunctionSurface mesh){return mesh.quads.stream().filter(q->q.layer()==JunctionFaces.Layer.PAINT)
            .mapToDouble(q->area(q.a(),q.b(),q.c())+area(q.a(),q.c(),q.d())).sum();}
    private static JunctionSurface surface(SpatialRoads index,RoadGraph.Segment road,boolean masks){
        var id=road.edge().id();var path=index.ribbon(id);
        return new JunctionSurface(path,road.edge().profile(),RoadPaint.strips(road,path,path),index.laneMasks(id),index.mouthPaint(id),masks?index.goreMasks(id):List.of());
    }
    private static void socket(){
        var p=CrossSection.TWO_LANE;var a=new RoadGraph.Node(UUID.randomUUID(),new Point3(0,20,0));var seam=new RoadGraph.Node(UUID.randomUUID(),new Point3(20,20,0),Map.of(),null,TrafficSignals.NONE,true);
        var b=new RoadGraph.Node(UUID.randomUUID(),new Point3(160,20,0));var alignment=UUID.randomUUID();
        var first=straight(a,seam,p,alignment);var last=straight(seam,b,p,alignment);
        var socket=new RoadGraph.LaneSocket(seam.id(),LaneTapers.lanes(p).get(1).id(),first.edge().endPort(),last.edge().startPort(),1);
        var start=new RoadGraph.Node(UUID.randomUUID(),new Point3(20,20,p.width()/2),Map.of(),socket);
        var end=new RoadGraph.Node(UUID.randomUUID(),new Point3(100,20,35));
        var rampProfile=StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(s->s.id().equals("r1")).findFirst().orElseThrow();
        var ramp=new RoadGraph.Segment(start,end,new RoadGraph.Edge(UUID.randomUUID(),new UUID(0,49),start.id(),end.id(),new Point3(45,20,p.width()/2),new Point3(80,20,26),rampProfile,5));
        var index=new SpatialRoads();for(var r:List.of(first,last,ramp))index.install(r);
        check(!index.goreMasks(last.edge().id()).isEmpty(),"socket host has no native closed-area masks");
        check(index.fixtures(ramp.edge().id()).stream().anyMatch(f->f.surface()==RoadFixtures.Surface.ROAD_MARKING),"socket ramp lost its native guide paint");
        var original=surface(index,last,false);var clipped=surface(index,last,true);
        check(area(original)>area(clipped)+.01,"normal lane lines still traverse socket gore");
        check(original.quads.stream().filter(q->q.layer()!=JunctionFaces.Layer.PAINT).toList().equals(clipped.quads.stream().filter(q->q.layer()!=JunctionFaces.Layer.PAINT).toList()),"closed hatch masks removed pavement/walls");
        var masks=index.goreMasks(last.edge().id());var fixtures=index.fixtures(ramp.edge().id());
        for(int frame=0;frame<1000;frame++)check(index.goreMasks(last.edge().id())==masks&&index.fixtures(ramp.edge().id())==fixtures,"unchanged frames rebuild native socket geometry");
        index.remove(ramp.edge().id());check(index.goreMasks(last.edge().id()).isEmpty(),"removing the ramp leaves stale closed masks");
        check(area(surface(index,last,true))>area(clipped)+.01,"host edge line did not return after removal");
        index.install(ramp);check(!index.goreMasks(last.edge().id()).isEmpty()&&index.fixtures(ramp.edge().id())!=fixtures,"re-adding a socket ramp failed to rebuild");
    }
    private static void interchange(){
        var roads=InterchangeLayout.place(InterchangeLayout.Style.CLOVERLEAF,new UUID(0,49),new Point3(0,0,0),0,false).roads();
        var measured=RampMouths.layout(roads);var ramp=measured.mouths().stream().filter(m->m.ramp().pieces().size()>3).findFirst().orElseThrow().ramp();
        var index=new SpatialRoads();var through=roads.stream().filter(r->!r.edge().profile().roadClass().connector()).toList();
        for(var r:through)index.install(r);
        for(var r:ramp.pieces())if(r.edge().interchange().terminalFlags()==0)index.install(r);
        for(var r:ramp.pieces())if(r.edge().interchange().terminalFlags()==0)check(index.fixtures(r.edge().id()).stream().noneMatch(p->p.surface()==RoadFixtures.Surface.ROAD_MARKING),"loading middle chunks synthesized a false ramp mouth");
        for(var r:ramp.pieces())if(r.edge().interchange().terminalFlags()!=0)index.install(r);
        check(ramp.pieces().stream().flatMap(r->index.fixtures(r.edge().id()).stream()).anyMatch(p->p.surface()==RoadFixtures.Surface.ROAD_MARKING),"actual ramp ends did not rebuild after chunk arrival");
        // Production layout: one cold native build; warm frame reads retain both immutable objects.
        var full=new SpatialRoads();for(var r:roads)full.install(r);
        long before=System.nanoTime();int count=0;RoadGraph.Segment clipped=null;List<RoadEnvelope.Deck> mask=null;List<RoadFixtures.Part> fixtures=null;
        for(var r:roads){var m=full.goreMasks(r.edge().id());if(!m.isEmpty()&&clipped==null){clipped=r;mask=m;fixtures=full.fixtures(r.edge().id());}}
        long cold=System.nanoTime()-before;
        for(var r:roads)count+=full.fixtures(r.edge().id()).stream().filter(p->p.surface()==RoadFixtures.Surface.ROAD_MARKING).count();
        check(clipped!=null,"native cloverleaf has no clipped lane surface");before=System.nanoTime();
        int reused=0;for(int frame=0;frame<10000;frame++)if(full.goreMasks(clipped.edge().id())==mask&&full.fixtures(clipped.edge().id())==fixtures)reused++;
        check(reused==10000,"warm frame reads rebuilt cached geometry");
        System.out.println("Native cloverleaf: "+count+" paint parts; cold group paint/mask cache "+cold/1e6+" ms; "+reused+" reused reads in "+(System.nanoTime()-before)/1e6+" ms (headless CPU diagnostic, not FPS)");
    }
    public static int run(){checks=0;socket();interchange();return checks+SharedRampSurfaceVerification.run();}
    public static void main(String[] args){System.out.println("checks="+run());}
    private NativeRampSurfaceVerification(){}
}
