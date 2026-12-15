package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.gametest.*;

@GameTestHolder("splineroads")
@PrefixGameTestTemplate(false)
public final class FlatRoadTests {
    @GameTest(template="flat_plot")
    public static void groundAndSave(GameTestHelper h) {
        var level=h.getLevel();
        var p=net.minecraftforge.common.util.FakePlayerFactory.get(level,
                new com.mojang.authlib.GameProfile(UUID.randomUUID(),"SRGroundTest"));
        var origin=h.absolutePos(new BlockPos(2,2,6));
        p.moveTo(origin.getX(),origin.getY(),origin.getZ());
        var a=new RoadGraph.Node(UUID.randomUUID(),new Point3(origin.getX(),origin.getY(),origin.getZ()));
        var b=new RoadGraph.Node(UUID.randomUUID(),new Point3(origin.getX()+10,origin.getY(),origin.getZ()+2));
        RoadCurve curve=RoadCurve.line(a.position(),b.position());
        var edge=new RoadGraph.Edge(UUID.randomUUID(),p.getUUID(),a.id(),b.id(),curve.out(),curve.in(),CrossSection.TWO_LANE,5);
        var segment=new RoadGraph.Segment(a,b,edge);
        var geometry=SpatialRoads.Geometry.of(segment);
        for(var c:geometry.cells()){
            BlockPos ground=new BlockPos(c.x(),origin.getY()-1,c.z());
            level.setBlockAndUpdate(ground,Blocks.STONE.defaultBlockState());
            for(int i=1;i<=5;i++)level.setBlockAndUpdate(ground.above(i),Blocks.AIR.defaultBlockState());
        }
        EditorServer.checkGround(p,geometry);
        var store=GraphStorage.in(level);
        store.spatial.validate(geometry);
        store.graph.insert(store.graph.revision(),segment);
        store.spatial.add(geometry);
        store.setDirty();
        var loaded=GraphStorage.read(store.save(new CompoundTag()));
        h.assertTrue(segment.equals(loaded.graph.segment(edge.id())),"保存读取改变了路段");
        h.assertTrue(loaded.spatial.get(edge.id()).cells().equals(geometry.cells()),"重载后占用区不同");
        for(var c:geometry.cells()){
            var base=new BlockPos(c.x(),origin.getY()-1,c.z());
            h.assertTrue(level.getBlockState(base).is(Blocks.STONE),"改变了原版承载方块");
            h.assertTrue(level.getBlockState(base.above()).isAir(),"产生额外碰撞方块");
        }
        var cell=geometry.cells().iterator().next();
        var floor=new BlockPos(cell.x(),origin.getY()-1,cell.z());
        level.setBlockAndUpdate(floor.above(5),Blocks.STONE.defaultBlockState());
        expectFailure(h,()->EditorServer.checkGround(p,geometry),"净空");
        level.setBlockAndUpdate(floor.above(5),Blocks.AIR.defaultBlockState());
        level.setBlockAndUpdate(floor,Blocks.AIR.defaultBlockState());
        expectFailure(h,()->EditorServer.checkGround(p,geometry),"承载");
        store.graph.remove(store.graph.revision(),edge.id(),p.getUUID());
        store.spatial.remove(edge.id());
        store.setDirty();
        h.succeed();
    }

    private static void expectFailure(GameTestHelper h,Runnable work,String reason){
        try{work.run();}catch(IllegalArgumentException e){
            h.assertTrue(e.getMessage().contains(reason),"意外的失败原因："+e.getMessage());
            return;
        }
        h.fail("应当检测到"+reason);
    }
}
