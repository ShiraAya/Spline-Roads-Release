package com.sora.splineroads.graph;

import com.sora.splineroads.legacy22.RoadGeometry.*;
import java.util.*;
import com.sora.splineroads.legacy22.RoadSurface;

/** Converts the graph station frame to the shared SR 2.2 geometry kernel. Both offsets point to driver's right. */
public final class ClassicRoads {
    public static V v(Point3 p){return new V(p.x(),p.y(),p.z());}
    public static Point3 point(V p){return new Point3(p.x(),p.y(),p.z());}
    public static Settings settings(CrossSection p){
        Style style;
        try{style=Style.valueOf(p.id().toUpperCase(Locale.ROOT).replace("_WALK",""));}
        catch(IllegalArgumentException unmatched){
            long lanes=LaneTapers.lanes(p).size();boolean two=p.bands().stream().anyMatch(b->b.direction()==CrossSection.Flow.REVERSE);
            style=p.roadClass().connector()?(lanes>=2?Style.R2:Style.R1):p.roadClass()==CrossSection.RoadClass.HIGHWAY?Style.H4_RAIL:
                two?(lanes>=6?Style.O6_YELLOW:lanes>=4?Style.O4_YELLOW:Style.O2_YELLOW):Style.O1_ONE;
        }
        return new Settings(Mode.CURVE,style,p.width(),.5,.35,90);
    }
    public static RoadForm surveyedForm(UUID group,RoadForm.Kind kind,Mesh mesh,RoadSurface.Geometry geometry,Point3 origin){
        var rows=mesh.samples().stream().map(s->new RoadForm.Row(ClassicRoads.point(s.center()).sub(origin),s.left().x(),s.left().z(),s.halfWidth()*2)).toList();
        var faces=new ArrayList<RoadForm.Face>();
        for(var f:geometry.pavement())add(f,f.texture()==RoadSurface.Texture.PLAIN?RoadForm.Layer.DECK:RoadForm.Layer.WALL,origin,faces);
        for(var f:geometry.markings())add(f,RoadForm.Layer.PAINT,origin,faces);
        return new RoadForm(group,kind,rows,faces);
    }
    private static void add(RoadSurface.Face f,RoadForm.Layer layer,Point3 origin,List<RoadForm.Face> faces){
        var vs=f.points();for(int i=2;i<vs.size();i++)faces.add(new RoadForm.Face(ClassicRoads.point(vs.get(0)).sub(origin),ClassicRoads.point(vs.get(i-1)).sub(origin),ClassicRoads.point(vs.get(i)).sub(origin),f.color(),layer));
    }
    public static Mesh mesh(RoadGraph.Segment road){
        var path=road.ribbon();var samples=new ArrayList<Sample>();
        for(var s:path.stations())samples.add(new Sample(v(s.center()),new V(s.rightX(),0,s.rightZ()),s.length(),road.edge().profile().width()*s.widthScale()/2));
        return com.sora.splineroads.legacy22.RoadRibbon.mesh(samples,settings(road.edge().profile()));
    }
    private ClassicRoads(){}
}
