package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.vehicle.Minecart;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.gametest.*;

@GameTestHolder("splineroads")
@PrefixGameTestTemplate(false)
public final class SlopeMovementTests {
    @GameTest(template="slope_plot")
    public static void pigRasterSlope(GameTestHelper h){ exercise(h,EntityType.PIG); }
    @GameTest(template="slope_plot")
    public static void cartRasterSlope(GameTestHelper h){ exercise(h,EntityType.MINECART); }
    @GameTest(template="slope_plot")
    public static void horseRasterSlope(GameTestHelper h){ exercise(h,EntityType.HORSE); }

    @GameTest(template="slope_plot",timeoutTicks=380)
    public static void vanillaMobFindsAndWalksElevatedRamp(GameTestHelper h){
        var level=h.getLevel();var base=h.absolutePos(new BlockPos(3,39,10));double x=base.getX()+.5,y=base.getY(),z=base.getZ()+.5;
        for(int i=-1;i<25;i++)for(int k=-4;k<=4;k++)for(int j=-3;j<=7;j++)level.setBlock(base.offset(i,j,k),net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(),2);
        var road=JunctionWorldTests.street(UUID.randomUUID(),x,y,z,x+24,y+2.4,z);var store=GraphStorage.in(level);store.graph.insert(store.graph.revision(),road);store.spatial.install(road);
        var pig=EntityType.PIG.create(level);pig.moveTo(x+1,y+.35,z,0,0);level.addFreshEntity(pig);
        pig.goalSelector.removeAllGoals(goal->true);pig.move(MoverType.SELF,new Vec3(0,-1,0));
        var dest=BlockPos.containing(x+16,y+1.6,z);var nav=pig.getNavigation();var route=nav.createPath(dest,0);
        h.assertTrue(route!=null&&route.canReach()&&route.getEndNode().y==base.getY()+2,"原版寻路未找到空中坡道目标");
        h.assertTrue(nav.moveTo(route,1),"原版导航无法启动");
        h.succeedWhen(()->{
            h.assertTrue(pig.getX()>x+14&&pig.getY()>y+1.2&&pig.onGround(),"生物尚未沿坡道走到目标");
            pig.discard();store.graph.remove(store.graph.revision(),road.edge().id(),road.edge().owner());store.spatial.remove(road.edge().id());
        });
    }

    private static void exercise(GameTestHelper h,EntityType<?> type){
        var level=h.getLevel();
        var base=h.absolutePos(new BlockPos(2,18,6));
        for(int x=0;x<=34;x++)for(int z=-5;z<=5;z++)for(int y=-1;y<=9;y++)
            level.setBlock(base.offset(x,y,z),net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(),2);
        var a=new RoadGraph.Node(UUID.randomUUID(),new Point3(base.getX(),base.getY(),base.getZ()));
        var b=new RoadGraph.Node(UUID.randomUUID(),new Point3(base.getX()+32,base.getY()+3.2,base.getZ()));
        var curve=RoadCurve.line(a.position(),b.position());
        var edge=new RoadGraph.Edge(UUID.randomUUID(),UUID.randomUUID(),a.id(),b.id(),curve.out(),curve.in(),CrossSection.TWO_LANE,5,RoadGraph.Structure.ELEVATED);
        var segment=new RoadGraph.Segment(a,b,edge);
        var store=GraphStorage.in(level);
        var geom=SpatialRoads.Geometry.of(segment);
        store.graph.insert(store.graph.revision(),segment);store.spatial.add(geom);
        Entity entity=type.create(level);
        try{
            entity.setPos(base.getX()+1,base.getY()+4,base.getZ());
            entity.move(MoverType.SELF,new Vec3(0,-5,0));
            double startHeight=entity.getBoundingBox().minY;
            var origin=new Vec3(base.getX()+4.08,base.getY()+4,base.getZ()+.5);
            var hit=level.clip(new net.minecraft.world.level.ClipContext(origin,origin.add(0,-8,0),net.minecraft.world.level.ClipContext.Block.COLLIDER,net.minecraft.world.level.ClipContext.Fluid.NONE,entity));
            h.assertTrue(hit.getType()==net.minecraft.world.phys.HitResult.Type.BLOCK&&Math.abs(hit.getLocation().y-base.getY()-.4125)<1e-5,"射线未命中 1/8 格坡面");
            h.assertTrue(entity.onGround() && startHeight>base.getY(),"原版实体未落在道路上");
            if(type==EntityType.MINECART){
                entity.move(MoverType.SELF,new Vec3(.25,-.08,0));
                h.assertTrue(entity.getX()<base.getX()+1.125&&entity.horizontalCollision,"无轨矿车应被下一个体素台阶阻挡");
                h.succeed();return;
            }
            for(int direction:new int[]{1,-1}){
                for(int i=0;i<96;i++){
                    double x=entity.getX(),floor=entity.getBoundingBox().minY;
                    entity.move(MoverType.SELF,new Vec3(direction*.25,-.08,0));
                    h.assertTrue(Math.abs(entity.getX()-x-direction*.25)<1e-5,"movement dx="+(entity.getX()-x)+" step="+i+" dir="+direction);
                    entity.move(MoverType.SELF,new Vec3(0,-.08,0));
                    double leading=entity.getBoundingBox().maxX-base.getX();
                    double top=base.getY()+Math.ceil((leading-1e-7)*8)/80.;
                    h.assertTrue(Math.abs(entity.getY()-top)<1e-5,"栅格坡面高度不符 "+entity.getY()+" / "+top);
                    h.assertTrue(entity.onGround(),"坡面步行中失去支撑");
                }
            }
            h.assertTrue(Math.abs(entity.getBoundingBox().minY-startHeight)<1e-5,"往返高度漂移");
            entity.move(MoverType.SELF,new Vec3(0,.42,0));
            h.assertTrue(entity.getBoundingBox().minY-startHeight>.4,"跳跃被坡面吸回");
        }finally{
            store.graph.remove(store.graph.revision(),edge.id(),edge.owner());store.spatial.remove(edge.id());entity.discard();
        }
        h.succeed();
    }
}
