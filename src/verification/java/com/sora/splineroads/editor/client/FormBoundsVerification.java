package com.sora.splineroads.editor.client;

import com.sora.splineroads.graph.*;
import java.util.List;
import java.util.UUID;

public final class FormBoundsVerification {
    public static int run() {
        var origin=new Point3(28,-60,-25);
        var end=origin.add(new Point3(0,0,8));
        var a=new RoadGraph.Node(new UUID(0,1),origin);
        var b=new RoadGraph.Node(new UUID(0,2),end);
        var curve=RoadCurve.line(origin,end);
        var profile=CrossSection.TWO_LANE;
        var edge=new RoadGraph.Edge(new UUID(0,3),new UUID(0,4),a.id(),b.id(),curve.out(),curve.in(),profile,5);
        var face=new RoadForm.Face(new Point3(-14,0,68),new Point3(22,0,77),new Point3(7,2,84),0x777777,RoadForm.Layer.DECK);
        var form=new RoadForm(edge.id(),RoadForm.Kind.CLASSIC_TURN,List.of(
                new RoadForm.Row(new Point3(0,0,0),1,0,profile.width()),
                new RoadForm.Row(new Point3(0,0,8),1,0,profile.width(),new RoadRibbon.Widening(-1,1,4),90)),
                List.of(face));
        var segment=new RoadGraph.Segment(a,b,edge.withForm(form));
        var path=segment.ribbon();
        var bounds=new CityEditor.Surface(segment,path,1).bounds;
        for(var p:List.of(origin.add(face.a()),origin.add(face.b()),origin.add(face.c()),
                path.stations().get(1).at(profile.width()/2))) {
            if(!bounds.inflate(1e-6).contains(p.x(),p.y(),p.z())) {
                throw new AssertionError("Junction saved outside centerline bounds was culled at "+p);
            }
        }
        return 1;
    }
    private FormBoundsVerification() {}
}
