package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.gametest.framework.*;
import net.minecraftforge.gametest.*;

@GameTestHolder("splineroads")
@PrefixGameTestTemplate(false)
public final class RailEdgeFeedbackTests {
    @GameTest(template="flat_plot")
    public static void meshEndsAndContactWireContinuations(GameTestHelper helper){
        verify();helper.succeed();
    }
    public static void verify(){
        var first=road(new Point3(.5,80,.5),new Point3(32.5,80,.5));
        var window=new RailCrossings.Window(UUID.randomUUID(),12.38,17.71,first.start().position(),0,0,2);
        var opened=new RoadGraph.Segment(first.start(),first.end(),first.edge().withCrossings(List.of(window)));
        var fixtures=RoadFixtures.fixed(opened,opened.ribbon());var ribbon=opened.ribbon();
        for(int side:new int[]{-1,1})for(double d:new double[]{0,12.38-.25,17.71+.25,32}){
            var at=ribbon.station(d).at(side*(opened.edge().profile().width()/2-.175));
            if(fixtures.stream().noneMatch(p->p.color()==0xff287958&&p.width()==.06&&p.height()==1.65&&p.a().distance(at)<1e-7))
                throw new AssertionError("Missing vertical mesh frame at station "+d);
        }
        var second=road(first.end().position(),new Point3(65.5,80,.5));
        var index=new SpatialRoads();index.install(first);
        var original=wires(index,first);
        if(original.stream().anyMatch(w->w.a().x()<1.15-1e-6||w.b().x()>31.85+1e-6))throw new AssertionError("Unsupported terminal wire");
        index.install(second);
        if(wires(index,first).stream().noneMatch(w->w.b().distance(new Point3(32.5,86.5,.5))<1e-7)
                ||wires(index,second).stream().noneMatch(w->w.a().distance(new Point3(32.5,86.5,.5))<1e-7))
            throw new AssertionError("Newly joined electrified beds did not meet");
        index.remove(second.edge().id());
        if(!wires(index,first).equals(original))throw new AssertionError("Wire remained after extension removal");
        var parallel=road(new Point3(32.5,80,1.5),new Point3(65.5,80,1.5));index.install(parallel);
        if(!wires(index,first).equals(original))throw new AssertionError("Wire joined a nearby parallel track");
        var diagonal=road(new Point3(1.5,80,2.5),new Point3(19.5,84,20.5));
        var limits=RailEmbankment.fillLimits(diagonal.edge(),diagonal.ribbon());
        if(limits.values().stream().noneMatch(Double::isFinite)||!limits.containsValue(Double.NEGATIVE_INFINITY))
            throw new AssertionError("Missing graded embankment edge/cap clipping");
    }
    private static List<RoadFixtures.Part> wires(SpatialRoads index,RoadGraph.Segment road){
        return index.fixtures(road.edge().id()).stream().filter(p->p.color()==0xff444a4d).toList();
    }
    public static RoadGraph.Segment road(Point3 a,Point3 b){
        var id=UUID.randomUUID();var track=new RoadGraph.RailPath(List.of("qa:"+id),List.of(a,b));
        var f=new RailFittings(true,true,true,16,6.5,true,RailFittings.Fence.MESH);
        var bed=RailBeds.joined(List.of(track),f,8);
        var from=new RoadGraph.Node(UUID.randomUUID(),a);var to=new RoadGraph.Node(UUID.randomUUID(),b);
        var policy=BoundaryMesh.Policy.EMBANKMENT;
        return new RoadGraph.Segment(from,to,new RoadGraph.Edge(id,id,from.id(),to.id(),a,b,RailBeds.profile(8,true),6,
                RoadGraph.Structure.GROUND,bed.path(),policy,policy,true));
    }
}
