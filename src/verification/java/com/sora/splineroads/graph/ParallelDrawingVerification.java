package com.sora.splineroads.graph;

import java.util.*;

/** Checks exact horizontal-distance meaning, curved references and flattened height. */
public final class ParallelDrawingVerification {
    private static int checks;
    private static double savedJoinError,savedStationError,savedParameterError,savedCenterError;
    private static void check(boolean value,String message){checks++;if(!value)throw new AssertionError(message);}
    private static RoadGraph.Segment road(RoadCurve curve){
        var a=new RoadGraph.Node(UUID.randomUUID(),curve.start());var b=new RoadGraph.Node(UUID.randomUUID(),curve.end());
        return new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),UUID.randomUUID(),a.id(),b.id(),curve.out(),curve.in(),CrossSection.TWO_LANE,5,RoadGraph.Structure.AUTO));
    }
    public static void main(String[] args){
        var straight=road(RoadCurve.line(new Point3(0,55,0),new Point3(160,85,0)));
        for(int side:new int[]{-1,1}){
            var curves=ParallelRoadGeometry.curves(List.of(straight),12,side,71.25);
            check(curves.size()==1,"a straight reference became many curves");
            for(int i=0;i<=10;i++){var p=curves.get(0).at(i/10d);check(Math.abs(p.z()-side*12)<1e-8&&Math.abs(p.y()-71.25)<1e-8,"parallel drawing did not use fixed horizontal distance and one world-Y plane");}
            check(ParallelRoadGeometry.side(List.of(straight),new Point3(80,-30,side*30))==side,"side picking changed with height");
        }
        var start=new Point3(100,50,0);var middle=new Point3(Math.sqrt(5000),80,Math.sqrt(5000));var end=new Point3(0,60,100);
        var circle=CircularRoute.through(start,middle,end);var pieces=CircularRoute.segments(road(RoadCurve.line(start,end)),circle);
        var reference=ParallelRoadGeometry.alignment(pieces,pieces.get(pieces.size()-1).edge().id());
        check(reference.size()==pieces.size(),"selecting one cut of a circular road lost the rest of the alignment");
        for(int side:new int[]{-1,1}){
            var curves=ParallelRoadGeometry.curves(reference,15,side,74);
            Point3 previous=null;
            for(var curve:curves){
                if(previous!=null)check(previous.distance(curve.start())<1e-6,"offset circular pieces disconnected");
                for(int i=0;i<=8;i++){var p=curve.at(i/8d);check(Math.abs(Math.hypot(p.x(),p.z())-(100-side*15))<.06,"circular reference did not retain constant radius offset");check(Math.abs(p.y()-74)<1e-8,"source grades leaked into chosen drawing plane");}
                previous=curve.end();
            }
        }
        var curved=road(new RoadCurve(new Point3(0,40,0),new Point3(45,80,0),new Point3(75,45,65),new Point3(130,60,65)));
        var offset=ParallelRoadGeometry.curves(List.of(curved),10,1,66);var source=curved.curve().samples(.0005);
        for(var curve:offset)for(int i=0;i<=5;i++){
            var p=curve.at(i/5d);double nearest=Double.POSITIVE_INFINITY;
            for(int j=1;j<source.size();j++){
                var a=source.get(j-1);var b=source.get(j);double dx=b.x()-a.x(),dz=b.z()-a.z();double t=Math.max(0,Math.min(1,((p.x()-a.x())*dx+(p.z()-a.z())*dz)/(dx*dx+dz*dz)));
                nearest=Math.min(nearest,Math.hypot(p.x()-a.x()-t*dx,p.z()-a.z()-t*dz));
            }
            check(Math.abs(nearest-10)<.04,"curved reference did not preserve the requested distance");
        }
        coupledEndpoints();savedRanges();wideNodeSnapping();
        System.out.println("ParallelDrawingVerification: "+checks+" checks passed");
    }
    private static void coupledEndpoints(){
        var source=List.of(RoadCurve.line(new Point3(0,60,0),new Point3(200,90,0)));
        var range=new ParallelRoadGeometry.Range(.2,.6,14,75);
        var moved=range.moveEndpoint(source,true,new Point3(30,75,22),false);
        var curves=ParallelRoadGeometry.curves(source,moved);
        check(curves.get(0).start().distance(new Point3(30,75,22))<.001,"dragged start did not follow the pointer");
        check(curves.get(0).end().distance(new Point3(120,75,22))<.001,"other endpoint did not follow the new parallel spacing");
        moved=moved.moveEndpoint(source,false,new Point3(150,75,-12),false);
        curves=ParallelRoadGeometry.curves(source,moved);
        check(curves.get(0).start().distance(new Point3(30,75,-12))<.001,"dragged end did not update start spacing");
        check(curves.get(0).end().distance(new Point3(150,75,-12))<.001,"longitudinal endpoint adjustment changed the wrong end");
        var raised=moved.moveEndpoint(source,false,new Point3(150,82,-12),true);
        check(raised.from()==moved.from()&&raised.to()==moved.to()&&raised.lateral()==moved.lateral()&&raised.y()==82,"vertical drag changed the parallel interval");
        var curved=List.of(new RoadCurve(new Point3(0,60,0),new Point3(40,60,0),new Point3(60,60,80),new Point3(100,60,80)));
        var selection=new ParallelRoadGeometry.Range(.15,.85,7,60);
        var target=ParallelRoadGeometry.point(curved,.3,11,60);
        var adjusted=selection.moveEndpoint(curved,true,target,false);
        check(Math.abs(adjusted.from()-.3)<.001&&Math.abs(adjusted.lateral()-11)<.001&&adjusted.to()==.85,"curved reference endpoint projection failed");
        var reverse=ParallelRoadGeometry.curves(curved,new ParallelRoadGeometry.Range(.85,.3,11,60));
        var forward=ParallelRoadGeometry.curves(curved,adjusted);
        check(reverse.get(0).start().distance(forward.get(forward.size()-1).end())<.001&&reverse.get(reverse.size()-1).end().distance(forward.get(0).start())<.001,"reverse-drawn parallel interval was not reversed");
    }
    private static void savedRanges(){
        var original=road(new RoadCurve(new Point3(0,60,0),new Point3(30,68,0),new Point3(60,65,30),new Point3(60,72,60)));
        var path=original.ribbon();var rows=new ArrayList<RoadForm.Row>();var faces=new ArrayList<RoadForm.Face>();
        for(var s:path.stations())rows.add(new RoadForm.Row(s.center().sub(original.start().position()),s.rightX(),s.rightZ(),original.edge().profile().width()));
        for(var d:RoadEnvelope.decks(path,original.edge().profile(),5))faces.add(new RoadForm.Face(d.a().sub(original.start().position()),d.b().sub(original.start().position()),d.c().sub(original.start().position()),0x777777,RoadForm.Layer.DECK));
        var form=RoadForm.decode(new RoadForm(UUID.randomUUID(),RoadForm.Kind.ACCESS_HOST,rows,faces).encode());
        var formed=new RoadGraph.Segment(original.start(),original.end(),original.edge().withForm(form));
        var knots=path.stations().stream().map(s->new InterchangeLayout.Knot(s.center(),original.edge().profile().width())).toList();
        var piece=new InterchangeLayout.Piece(UUID.randomUUID(),InterchangeLayout.Style.DIAMOND,0,"parallel curved reference",knots);
        var interchange=new RoadGraph.Segment(original.start(),original.end(),original.edge().withInterchange(piece));
        var host=road(RoadCurve.line(new Point3(0,60,0),new Point3(360,60,0)));
        host=new RoadGraph.Segment(host.start(),host.end(),host.edge().withProfile(StandardSections.divided(6,CrossSection.RoadClass.ORDINARY,"green")));
        var target=road(RoadCurve.line(new Point3(260,72,30),new Point3(320,72,30)));
        target=new RoadGraph.Segment(target.start(),target.end(),target.edge().withStructure(RoadGraph.Structure.ELEVATED));
        var landing=DrawnAccess.landing(host,120,target.edge().profile(),false);var end=target.start().position();
        var alignment=new RoadCurve(landing,landing.add(new Point3(50,0,0)),end.sub(new Point3(50,0,0)),end);
        var start=new RoadGraph.Node(UUID.randomUUID(),landing);
        var drawn=new RoadGraph.Segment(start,target.start(),new RoadGraph.Edge(UUID.randomUUID(),host.edge().owner(),start.id(),target.start().id(),alignment.out(),alignment.in(),target.edge().profile(),5,RoadGraph.Structure.AUTO));
        var built=DrawnAccess.plan(List.of(host),host,120,target,target.start().id(),List.of(drawn),host.edge().owner());
        var access=built.stream().filter(r->r.edge().form()!=null&&r.edge().form().kind()==RoadForm.Kind.ACCESS_LINK).findFirst().orElseThrow();
        for(var reference:List.of(formed,interchange,access))savedRange(reference);
        System.out.printf(Locale.ROOT,"PARALLEL_SAVED_RANGE fixtures=3 max_join_error=%.12g max_station_error=%.12g max_parameter_offset_error=%.12g max_center_chord_error=%.12g%n",
                savedJoinError,savedStationError,savedParameterError,savedCenterError);
    }
    private static void savedRange(RoadGraph.Segment road){
        var rows=road.ribbon().stations();var source=ParallelRoadGeometry.sources(List.of(road));
        check(source.size()==rows.size()-1,"saved reference lost a surveyed source interval");
        for(int i=0;i<source.size();i++)for(int j=1;j<8;j++){
            var point=source.get(i).at(j/8d);var a=rows.get(i).center();var b=rows.get(i+1).center();
            double dx=b.x()-a.x(),dz=b.z()-a.z(),at=Math.max(0,Math.min(1,((point.x()-a.x())*dx+(point.z()-a.z())*dz)/(dx*dx+dz*dz)));
            savedCenterError=Math.max(savedCenterError,Math.hypot(point.x()-a.x()-dx*at,point.z()-a.z()-dz*at));
            check(savedCenterError<.025,"saved Hermite source departs from the surveyed centerline beyond its sampling tolerance");
        }
        for(int side:new int[]{-1,1}){
            double lateral=12*side,y=81.25,from=.35,to=source.size()-.45;
            for(int i=0;i<rows.size();i++){
                var row=rows.get(i);double length=Math.hypot(row.rightX(),row.rightZ());
                var expected=new Point3(row.center().x()+lateral*row.rightX()/length,y,row.center().z()+lateral*row.rightZ()/length);
                savedStationError=Math.max(savedStationError,ParallelRoadGeometry.point(source,i,lateral,y).distance(expected));
                check(savedStationError<1e-7,"parallel offset lost the saved row bearing or moved a surveyed station");
            }
            var forward=ParallelRoadGeometry.curves(source,new ParallelRoadGeometry.Range(from,to,lateral,y));
            var backward=ParallelRoadGeometry.curves(source,new ParallelRoadGeometry.Range(to,from,lateral,y));
            check(forward.size()==backward.size(),"reverse saved interval changed its subdivision");
            for(int i=0;i<forward.size();i++){
                var curve=forward.get(i);var reverse=backward.get(backward.size()-1-i);
                if(i>0){savedJoinError=Math.max(savedJoinError,forward.get(i-1).end().distance(curve.start()));check(savedJoinError<1e-7,"saved parallel range has a gap between offset intervals");}
                for(int j=0;j<=8;j++)check(curve.at(j/8d).distance(reverse.at(1-j/8d))<1e-7,"reverse saved range changed its actual geometry");
            }
            check(forward.get(0).start().distance(ParallelRoadGeometry.point(source,from,lateral,y))<1e-7&&
                    forward.get(forward.size()-1).end().distance(ParallelRoadGeometry.point(source,to,lateral,y))<1e-7,"saved short range changed its chosen endpoints");
            for(int i=0;i<source.size();i++)parameterError(source.get(i),i==0?from:0,i+1==source.size()?to-i:1,lateral,y,0);
        }
    }
    private static void parameterError(RoadCurve source,double from,double to,double lateral,double y,int depth){
        var fitted=ParallelRoadGeometry.curves(List.of(source),new ParallelRoadGeometry.Range(from,to,lateral,y));
        if(fitted.size()>1){check(depth<20,"parallel fit never converged");double mid=(from+to)/2;parameterError(source,from,mid,lateral,y,depth+1);parameterError(source,mid,to,lateral,y,depth+1);return;}
        for(int i=0;i<=32;i++){
            double f=i/32d,t=from+(to-from)*f;var center=source.at(t);var tangent=source.tangent(t);double length=Math.hypot(tangent.x(),tangent.z());
            var exact=new Point3(center.x()-lateral*tangent.z()/length,y,center.z()+lateral*tangent.x()/length);
            savedParameterError=Math.max(savedParameterError,exact.distance(fitted.get(0).at(f)));
            check(savedParameterError<=ParallelRoadGeometry.TOLERANCE+1e-6,"saved range exceeds the parametric normal-offset fit tolerance");
        }
    }
    private static void wideNodeSnapping(){
        var profile=StandardSections.divided(6,CrossSection.RoadClass.ORDINARY,"green");
        var source=road(RoadCurve.line(new Point3(100,81,0),new Point3(200,81,0)));
        source=new RoadGraph.Segment(source.start(),source.end(),source.edge().withProfile(profile));
        var modes=EnumSet.of(RoadSnapping.Mode.NODE,RoadSnapping.Mode.EDGE,RoadSnapping.Mode.TANGENT);
        var edge=new Point3(199.5,81,profile.width()/2-.4);
        var hit=RoadSnapping.find(edge,List.of(source),modes,1.5);
        check(hit!=null&&hit.mode()==RoadSnapping.Mode.NODE&&hit.node().equals(source.end().id()),"wide bridge's visible end failed to snap");
        check(hit.point().equals(source.end().position()),"endcap snapping lost the actual graph node identity");
        check(RoadSnapping.find(edge.add(new Point3(0,-6,0)),List.of(source),EnumSet.of(RoadSnapping.Mode.NODE),1.5)==null,"wide node snap crossed a vertical road level");
        check(RoadSnapping.find(new Point3(170,81,0),List.of(source),EnumSet.of(RoadSnapping.Mode.NODE),1.5)==null,"middle of the road snapped to an unrelated end");
        check(RoadSnapping.find(edge,List.of(source),EnumSet.of(RoadSnapping.Mode.NODE),1.5,true)==null,"ordinary endcap snapping changed lane-aware ramp endpoint picking");
    }
    private ParallelDrawingVerification(){}
}
