package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.gametest.framework.*;
import net.minecraftforge.gametest.*;

@GameTestHolder("splineroads") @PrefixGameTestTemplate(false)
public final class RailPlanterPavementTests {
    private static final Point3 DOWN=new Point3(0,-1,0);

    @GameTest(template="flat_plot")
    public static void savedCrossingAsphaltMeetsPlanterStone(GameTestHelper h){
        var green=new CrossSection.Band("garden",CrossSection.Kind.PLANTING,CrossSection.Flow.NONE,2,.18,"minecraft:grass_block");
        var motor=new CrossSection.Band("car",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4,0,"splineroads:road/asphalt");
        var cycle=new CrossSection.Band("cycle",CrossSection.Kind.CYCLE,CrossSection.Flow.FORWARD,3,0,"splineroads:road/asphalt");
        var profile=new CrossSection("rail_garden",1,List.of(motor,green,cycle));
        var start=new RoadGraph.Node(UUID.randomUUID(),new Point3(0,35,0));
        var end=new RoadGraph.Node(UUID.randomUUID(),new Point3(36,35,12));
        var curve=RoadCurve.line(start.position(),end.position());
        var edge=new RoadGraph.Edge(UUID.randomUUID(),UUID.randomUUID(),start.id(),end.id(),curve.out(),curve.in(),profile,5,RoadGraph.Structure.GROUND);
        var window=new RailCrossings.Window(UUID.randomUUID(),12.6,18.2,start.position(),0,0,0);
        var saved=GraphStorage.writeSegment(new RoadGraph.Segment(start,end,edge.withCrossings(List.of(window))));
        var road=GraphStorage.readSegment(saved);var index=new SpatialRoads();index.install(road);
        var path=index.ribbon(edge.id());var mesh=CartographicMesh.capture(index,edge.id());
        var parts=index.fixtures(edge.id());double lateral=.5;
        for(int side:new int[]{-1,1}){
            double limit=side<0?window.from():window.to();
            for(double outside:new double[]{.005,.125,.245}){
                double d=limit+side*outside;var p=path.station(d).at(lateral);
                var ray=p.add(new Point3(0,3,0));
                h.assertTrue(path.asphaltSurface(green,d,lateral)&&has(mesh,ray,CartographicMesh.Material.ASPHALT)&&!has(mesh,ray,CartographicMesh.Material.GREEN),
                    "Exposed grass between rail crossing pavement and planter at "+d);
                h.assertTrue(index.solid(edge.id()).stream().anyMatch(f->Math.abs(f.ray(ray,DOWN)-3)<1e-6)
                        &&parts.stream().filter(RoadFixtures.Part::solid).flatMap(f->f.collision().stream()).noneMatch(f->Double.isFinite(f.ray(ray,DOWN))),
                    "Rail crossing margin has a raised or missing road surface at "+d);
            }
            var nose=path.station(limit+side*.27).at(lateral).add(new Point3(0,3,0));
            h.assertTrue(has(mesh,nose,CartographicMesh.Material.CONCRETE)&&parts.stream().filter(f->f.surface()==RoadFixtures.Surface.CONCRETE)
                    .flatMap(f->f.collision().stream()).anyMatch(f->Double.isFinite(f.ray(nose,DOWN))),"Stone curb missing beyond the asphalt");
            var garden=path.station(limit+side*.9).at(lateral).add(new Point3(0,3,0));
            h.assertTrue(!path.asphaltSurface(green,limit+side*.9,lateral)&&has(mesh,garden,CartographicMesh.Material.GREEN)
                    &&parts.stream().filter(f->f.surface()==RoadFixtures.Surface.SOIL).flatMap(f->f.collision().stream()).anyMatch(f->Double.isFinite(f.ray(garden,DOWN))),
                "Intact planter was paved over behind its stone curb");
        }
        h.succeed();
    }
    private static boolean has(CartographicMesh mesh,Point3 above,CartographicMesh.Material material){
        return mesh.faces.stream().anyMatch(f->f.color()!=0&&f.material()==material&&Double.isFinite(f.triangle().ray(above,DOWN)));
    }
    private RailPlanterPavementTests(){}
}
