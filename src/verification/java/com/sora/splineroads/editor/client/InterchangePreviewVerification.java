package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.SpatialRoads;
import com.sora.splineroads.graph.*;
import java.util.*;

/** Exercise the same cached geometry bundle consumed by the automatic-interchange preview. */
public final class InterchangePreviewVerification {
    private static void check(boolean value,String why){if(!value)throw new AssertionError(why);}
    private static double triangle(Point3 a,Point3 b,Point3 c){
        return Math.abs((b.x()-a.x())*(c.z()-a.z())-(b.z()-a.z())*(c.x()-a.x()))/2;
    }
    private static double paintArea(JunctionSurface mesh){
        return mesh.quads.stream().filter(q->q.layer()==JunctionFaces.Layer.PAINT)
            .mapToDouble(q->triangle(q.a(),q.b(),q.c())+triangle(q.a(),q.c(),q.d())).sum();
    }
    public static int run(){
        var plan=InterchangeLayout.place(InterchangeLayout.Style.CLOVERLEAF,new UUID(0,41),new Point3(0,64,0),0,false);
        var index=new SpatialRoads();for(var road:plan.roads())index.install(road);
        CityEditor.Surface clipped=null;CityEditor.PreviewGeometry clippedGeometry=null;
        boolean hasHatching=false,hasRails=false,hasExit=false;int checks=0;
        for(var road:plan.roads()){
            var id=road.edge().id();boolean needsPaint=clipped==null&&!index.goreMasks(id).isEmpty();
            boolean needsExit=!hasExit&&road.edge().gantries().stream().anyMatch(g->g.kind()==Gantries.Kind.FORK);
            boolean needsFixtures=!hasHatching||!hasRails;
            if(!needsPaint&&!needsExit&&!needsFixtures)continue;
            var surface=new CityEditor.Surface(road,road.ribbon(),0);var geometry=surface.interchangeGeometry(index);
            check(geometry.ribbon()==index.ribbon(id)&&geometry.fixtures()==index.fixtures(id),"preview rebuilt a separate pavement or fixture model");checks++;
            hasHatching|=geometry.fixtures().stream().anyMatch(p->p.visible()&&p.surface()==RoadFixtures.Surface.ROAD_MARKING);
            hasRails|=road.edge().gantries().isEmpty()&&geometry.fixtures().stream().anyMatch(p->p.visible()&&p.surface()==RoadFixtures.Surface.METAL&&p.height()>.08);
            if(needsPaint){
                check(geometry.mouth()!=null,"native gore masks were not passed into preview pavement");
                var unmasked=new JunctionSurface(geometry.ribbon(),road.edge().profile(),geometry.paint(),index.laneMasks(id),index.mouthPaint(id));
                if(paintArea(unmasked)>paintArea(geometry.mouth())+.01){clipped=surface;clippedGeometry=geometry;}
            }
            if(needsExit){
                for(var sign:road.edge().gantries())if(sign.kind()==Gantries.Kind.FORK){
                    check(sign.post()!=null&&!sign.reverse(),"preview must use the original FORK post direction without another text reversal");
                    var approach=road.ribbon().station(Gantries.project(road.ribbon(),sign.anchor()));
                    for(var branch:sign.routes()){
                        var lane=LaneTapers.lanes(road.edge().profile()).stream().filter(l->l.id().equals(branch.lane())).findFirst().orElseThrow();
                        int direction=lane.flow()==CrossSection.Flow.REVERSE?-1:1;
                        check(Math.abs(sign.post().rightX()*approach.rightX()+sign.post().rightZ()*approach.rightZ()-direction)<1e-7,
                            "preview FORK plate is physically oriented toward its approaching lane");
                    }
                    check(geometry.fixtures().containsAll(Gantries.frameParts(sign,geometry.ribbon(),road.edge().profile(),false)),"preview omitted the automatic exit board or supports");
                    check(surface.signs.containsAll(Gantries.inscriptions(sign,road.ribbon(),road.edge().profile())),"preview omitted the exit text");
                    check(Gantries.inscriptions(sign,road.ribbon(),road.edge().profile()).isEmpty(),"automatic exit preview must leave its text blank");checks++;
                }
                hasExit=true;
            }
        }
        check(clipped!=null&&hasHatching&&hasRails&&hasExit,"preview did not consume real gore clipping, native hatching, guardrails and exits");checks++;
        for(int frame=0;frame<120;frame++){
            var repeated=clipped.interchangeGeometry(index);
            check(repeated==clippedGeometry&&repeated.mouth()==clippedGeometry.mouth()&&repeated.fixtures()==clippedGeometry.fixtures(),"stable preview frames rebuilt the native interchange geometry");
        }
        checks++;
        var isolated=new SpatialRoads();isolated.install(clipped.segment());
        var replaced=clipped.interchangeGeometry(isolated);
        check(replaced!=clippedGeometry&&replaced.fixtures()==isolated.fixtures(clipped.segment().edge().id()),"new preview retained geometry from the previous plan");checks++;
        return checks;
    }
    private InterchangePreviewVerification(){}
}
