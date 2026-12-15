package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.gametest.framework.*;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.minecraftforge.gametest.*;

@GameTestHolder("sr_surface_feedback")
@PrefixGameTestTemplate(false)
public final class CollisionColumnWorldTests {
    private static final BoundaryMesh.Policy OFF=new BoundaryMesh.Policy(BoundaryMesh.Mode.PROTECT,0,0,"");
    private static RoadGraph.Segment road(){
        var a=new RoadGraph.Node(UUID.randomUUID(),new Point3(-160.5,64.25,-32.5));
        var b=new RoadGraph.Node(UUID.randomUUID(),new Point3(-32.5,70.25,-16.5));
        var c=new RoadCurve(a.position(),new Point3(-120,65,20),new Point3(-80,69,-70),b.position());
        return new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),UUID.randomUUID(),a.id(),b.id(),
                c.out(),c.in(),CrossSection.TWO_LANE,5,RoadGraph.Structure.GROUND,RoadGraph.RailPath.NONE,OFF,OFF));
    }
    private static RoadGraph.Segment lift(RoadGraph.Segment road,double dy){
        var shift=new Point3(0,dy,0);
        return road.reshaped(road.start().moved(road.start().position().add(shift)),road.end().moved(road.end().position().add(shift)),
                road.edge().out().add(shift),road.edge().in().add(shift));
    }
    private static List<AABB> original(List<RoadEnvelope.Deck> faces,int x,int z){
        var boxes=new ArrayList<AABB>();
        for(var face:new LinkedHashSet<>(faces)){
            double thickness=Math.max(1./4096,face.thickness());
            if(face.flatOverColumn(x,z)){double y=face.a().y();boxes.add(Shapes.box(x,y-thickness,z,x+1,y,z+1).bounds());continue;}
            if(face.heights(x,z,x+1,z+1)==null)continue;
            int n=Math.max(face.a().y(),Math.max(face.b().y(),face.c().y()))-
                    Math.min(face.a().y(),Math.min(face.b().y(),face.c().y()))>1e-5?8:4;
            for(int j=0;j<n;j++){
                double z0=z+(double)j/n,z1=z+(j+1.)/n;int begin=0;double[] span=null;
                for(int i=0;i<=n;i++){
                    var next=i==n?null:face.heights(x+(double)i/n,z0,x+(i+1.)/n,z1);
                    if(Arrays.equals(span,next))continue;
                    if(span!=null)boxes.add(Shapes.box(x+(double)begin/n,span[0]-thickness,z0,x+(double)i/n,span[1],z1).bounds());
                    begin=i;span=next;
                }
            }
        }
        return boxes;
    }
    @GameTest(template="flat_plot",timeoutTicks=200)
    public static void indexedColumnsPreserveExactSlopedCollision(GameTestHelper h){
        var index=new SpatialRoads();var road=road();index.install(road);
        var faces=index.solid(road.edge().id());
        h.assertTrue(faces.size()>=16,"the test must exercise the indexed path");
        var cells=new LinkedHashSet<Footprint.Cell>();
        for(var face:faces){
            var p=face.a().mix(face.b(),.5).mix(face.c(),1./3);
            cells.add(new Footprint.Cell((int)Math.floor(p.x()),(int)Math.floor(p.z())));
        }
        for(var c:cells){
            var expected=original(faces,c.x(),c.z());
            var actual=index.columnShapes(h.getLevel(),c.x(),c.z(),50,90).stream().map(VoxelShape::bounds).toList();
            h.assertTrue(actual.equals(expected),"indexed collision changed shape precision or order at "+c);
        }
        h.succeed();
    }
    @GameTest(template="flat_plot",timeoutTicks=200)
    public static void indexedColumnsFollowEditUndoRemovalAndWorld(GameTestHelper h){
        var original=road();var raised=lift(original,8);var index=new SpatialRoads();index.install(original);
        var middle=original.ribbon().station(original.ribbon().length()*.5).center();
        var probe=new AABB(middle.x()-.02,middle.y()-.02,middle.z()-.02,middle.x()+.02,middle.y()+.02,middle.z()+.02);
        var level=h.getLevel();
        h.assertTrue(!index.collisionShapes(level,probe).isEmpty(),"original surface should populate the column cache");
        index.install(raised);
        h.assertTrue(index.collisionShapes(level,probe).isEmpty(),"editing must discard the old column collision");
        h.assertTrue(!index.collisionShapes(level,probe.move(0,8,0)).isEmpty(),"edited surface must appear at its new height");
        index.install(original);
        h.assertTrue(!index.collisionShapes(level,probe).isEmpty()&&index.collisionShapes(level,probe.move(0,8,0)).isEmpty(),
                "undo must restore only the original surface");
        index.remove(original.edge().id());
        h.assertTrue(index.collisionShapes(level,probe).isEmpty(),"deleted road must leave no cached collision");
        var nextWorld=new SpatialRoads();nextWorld.install(raised);
        h.assertTrue(nextWorld.collisionShapes(level,probe).isEmpty()&&!nextWorld.collisionShapes(level,probe.move(0,8,0)).isEmpty(),
                "another world's index must not inherit the previous world's surface");
        h.succeed();
    }
    private CollisionColumnWorldTests(){}
}
