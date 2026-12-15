package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.world.entity.*;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.gametest.*;

/** The flight height fast path must publish full collision synchronously on first landing. */
@GameTestHolder("sr_surface_feedback") @PrefixGameTestTemplate(false)
public final class FlightLandingWorldTests {
    @GameTest(template="flat_plot",batch="flight_landing_world",timeoutTicks=200)
    public static void cachedFlightColumnsSupportFirstLandingAndWalking(GameTestHelper h){
        var level=h.getLevel();var at=h.absolutePos(new BlockPos(512,28,1024));
        double x=at.getX()+.5,y=at.getY(),z=at.getZ()+.5;
        var a=new RoadGraph.Node(UUID.randomUUID(),new Point3(x,y,z));
        var b=new RoadGraph.Node(UUID.randomUUID(),new Point3(x+128,y+12.8,z));var c=RoadCurve.line(a.position(),b.position());
        var edge=new RoadGraph.Edge(UUID.randomUUID(),UUID.randomUUID(),a.id(),b.id(),c.out(),c.in(),CrossSection.TWO_LANE,5,RoadGraph.Structure.ELEVATED);
        var road=new RoadGraph.Segment(a,b,edge);var store=GraphStorage.in(level);var geometry=SpatialRoads.Geometry.of(road);
        for(long key:geometry.chunks())level.getChunk(ChunkPos.getX(key),ChunkPos.getZ(key));
        // This fixture deliberately uses the production dynamic road index without baked support
        // blocks: a first-contact omission cannot be hidden by native blocks under the entity.
        store.graph.insert(store.graph.revision(),road);store.spatial.add(geometry);
        var pig=Objects.requireNonNull(EntityType.PIG.create(level));
        try{
            pig.setPos(x+1,y+30,z);
            for(int i=0;i<64;i++){
                pig.move(MoverType.SELF,new Vec3(1,0,0));
                h.assertTrue(Math.abs(pig.getX()-(x+2+i))<1e-6&&Math.abs(pig.getY()-(y+30))<1e-6,"高空经过被下方道路阻挡");
            }
            pig.move(MoverType.SELF,new Vec3(0,-50,0));
            supported(h,pig,x,y,"首次下降");
            for(int direction:new int[]{1,-1})for(int step=0;step<96;step++){
                double before=pig.getX();pig.move(MoverType.SELF,new Vec3(direction*.25,-.08,0));
                h.assertTrue(Math.abs(pig.getX()-before-direction*.25)<1e-5,"首次下降后的步行受阻");
                pig.move(MoverType.SELF,new Vec3(0,-.08,0));supported(h,pig,x,y,"步行 "+direction+" / "+step);
            }
            double before=pig.getY();
            store.graph.remove(store.graph.revision(),edge.id(),edge.owner());store.spatial.remove(edge.id());
            pig.move(MoverType.SELF,new Vec3(0,-3,0));
            h.assertTrue(pig.getY()<before-2.9&&!pig.onGround(),"删除后保留了旧着地列的碰撞");
            System.out.println("FIX14_FLIGHT_LANDING high_steps=64 first_landing=true walk_steps=192 raster_eighths=true removal_invalidated=true");
        }finally{
            if(store.graph.segment(edge.id())!=null){store.graph.remove(store.graph.revision(),edge.id(),edge.owner());store.spatial.remove(edge.id());}
            pig.discard();
        }
        h.succeed();
    }
    private static void supported(GameTestHelper h,Entity entity,double x,double y,String stage){
        double leading=entity.getBoundingBox().maxX-x;
        double expected=y+Math.ceil((leading-1e-7)*8)/80.;
        h.assertTrue(entity.onGround()&&Math.abs(entity.getY()-expected)<1e-5,"未即时获得完整 1/8 格坡面支撑: "+stage+" actual="+entity.getY()+" expected="+expected);
    }
    private FlightLandingWorldTests(){}
}
