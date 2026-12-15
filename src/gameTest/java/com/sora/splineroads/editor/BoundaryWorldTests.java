package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.gametest.*;

@GameTestHolder("splineroads")
@PrefixGameTestTemplate(false)
public final class BoundaryWorldTests {
    @GameTest(template="slope_plot")
    public static void queuedRoadRespectsWorldBorder(GameTestHelper h){
        var border=new net.minecraft.world.level.border.WorldBorder();border.setCenter(16,16);border.setSize(32);
        var owner=UUID.randomUUID();
        var near=JunctionWorldTests.street(owner,6,64,4.5,26,64,4.5);
        var needed=ConstructionJobs.chunks(border,List.of(),List.of(near));
        h.assertTrue(!needed.isEmpty(),"边界内部缺少施工区块");
        h.assertTrue(needed.stream().noneMatch(k->net.minecraft.world.level.ChunkPos.getZ(k)<0),"向边界外请求了区块");
        var outside=JunctionWorldTests.street(owner,6,64,2,26,64,2);
        boolean rejected=false;
        try{ConstructionJobs.chunks(border,List.of(),List.of(outside));}catch(IllegalArgumentException ex){rejected=true;}
        h.assertTrue(rejected,"中心线在界内但路面越界时未拒绝任务");
        border.setCenter(16.75,16.75);
        h.assertTrue(BuildWorkload.intersectsBorder(border,net.minecraft.world.level.ChunkPos.asLong(2,1)),"边界的不足一格宽区间仍应可用");
        h.succeed();
    }
    @GameTest(template="slope_plot")
    public static void liveTerrainAndCollision(GameTestHelper h){
        var level=h.getLevel();var base=h.absolutePos(new BlockPos(4,18,6));
        for(int x=0;x<=14;x++)for(int z=-6;z<=7;z++)for(int y=-3;y<=3;y++)
            level.setBlock(base.offset(x,y,z),Blocks.AIR.defaultBlockState(),2);
        // The deck ends at z+4.5. The nearest stone top is 1.5 m away and 1 m lower.
        for(int x=0;x<=14;x++)level.setBlockAndUpdate(base.offset(x,-2,6),Blocks.STONE.defaultBlockState());
        var a=new RoadGraph.Node(UUID.randomUUID(),new Point3(base.getX(),base.getY(),base.getZ()));
        var b=new RoadGraph.Node(UUID.randomUUID(),new Point3(base.getX()+14,base.getY(),base.getZ()));
        var curve=RoadCurve.line(a.position(),b.position());
        var protect=new BoundaryMesh.Policy(BoundaryMesh.Mode.PROTECT,2,2,"");
        var right=BoundaryMesh.Policy.AUTO.paint(8,10,protect);
        var edge=new RoadGraph.Edge(UUID.randomUUID(),UUID.randomUUID(),a.id(),b.id(),curve.out(),curve.in(),CrossSection.TWO_LANE,5,
            RoadGraph.Structure.AUTO,RoadGraph.RailPath.NONE,protect,right);
        var segment=new RoadGraph.Segment(a,b,edge);
        var store=GraphStorage.in(level);var geom=SpatialRoads.Geometry.of(segment);
        store.graph.insert(store.graph.revision(),segment);store.spatial.add(geom);
        var pig=EntityType.PIG.create(level);
        try{
            var faces=ContinuousCollision.boundary(level,edge.id());
            h.assertTrue(!faces.isEmpty() && faces.stream().allMatch(f->f.side()==1 && f.material().equals("minecraft:stone")),"未连接到指定侧最近的石方块或端部与边坡材质不一致");
            h.assertTrue(faces.stream().noneMatch(f->f.cellX()>=base.getX()+8 && f.cellX()<base.getX()+10),"锁定里程产生补面");
            h.assertTrue(GraphStorage.read(store.save(new CompoundTag())).graph.segment(edge.id()).equals(segment),"边界区间重载丢失");
            pig.setPos(base.getX()+3.25,base.getY()+2,base.getZ()+5.3);
            pig.move(MoverType.SELF,new Vec3(0,-4,0));
            double fraction=(Math.floor((pig.getBoundingBox().minZ-base.getZ())*8)/8-4.5)/1.5;
            h.assertTrue(pig.onGround() && Math.abs(pig.getY()-(base.getY()-fraction))<1e-5,"实体没有落在补面上");
            for(int x=0;x<=14;x++)level.setBlockAndUpdate(base.offset(x,-2,6),Blocks.AIR.defaultBlockState());
            h.assertTrue(ContinuousCollision.boundary(level,edge.id()).isEmpty(),"移除目标方块后保留了旧补面");
            double old=pig.getY();pig.move(MoverType.SELF,new Vec3(0,-.4,0));
            h.assertTrue(pig.getY()<old-.39,"移除地形后残留了旧碰撞");
            for(int x=0;x<=14;x++)level.setBlockAndUpdate(base.offset(x,-3,6),Blocks.OAK_PLANKS.defaultBlockState());
            h.assertTrue(ContinuousCollision.boundary(level,edge.id()).stream().anyMatch(f->f.material().equals("minecraft:oak_planks")),"2 m 临界高差或新材质未被采样");
            h.assertTrue(level.getBlockState(base.offset(3,-1,5)).isAir(),"补面写入了原版地形");
        }finally{pig.discard();store.graph.remove(store.graph.revision(),edge.id(),edge.owner());store.spatial.remove(edge.id());}
        h.succeed();
    }
}
