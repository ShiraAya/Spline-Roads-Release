package com.sora.splineroads.editor;

import com.sora.splineroads.RoadCollisionBlocks;
import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.gametest.*;

@GameTestHolder("sr_surface_feedback") @PrefixGameTestTemplate(false)
public final class TunnelRoofContactWorldTests {
    @GameTest(template="flat_plot",timeoutTicks=760)
    public static void fractionalRoofAndLiveOverburden(GameTestHelper h){
        var level=h.getLevel();var origin=h.absolutePos(new BlockPos(0,18,0)).offset(9900,0,-19500);
        int x=origin.getX(),y=origin.getY(),z=origin.getZ(),coverY=y+8;
        for(int cx=(x-16)>>4;cx<=(x+36)>>4;cx++)for(int cz=(z-16)>>4;cz<=(z+16)>>4;cz++)level.getChunk(cx,cz);
        var brush=new BlockPos.MutableBlockPos();
        for(int dx=-1;dx<=20;dx++)for(int dz=-9;dz<=9;dz++)for(int dy=-2;dy<=11;dy++){
            var block=dy<2||dx>=8&&dy<=10?Blocks.STONE:Blocks.AIR;
            level.setBlock(brush.set(x+dx,y+dy,z+dz),block.defaultBlockState(),Block.UPDATE_CLIENTS|Block.UPDATE_KNOWN_SHAPE);
        }
        var player=net.minecraftforge.common.util.FakePlayerFactory.get(level,new com.mojang.authlib.GameProfile(UUID.randomUUID(),"RoofContact"));
        player.moveTo(x+9,y+12,z);
        var a=new RoadGraph.Node(UUID.randomUUID(),new Point3(x+.25,y+.2,z+.25));
        var b=new RoadGraph.Node(UUID.randomUUID(),new Point3(x+18.25,y+.2,z+.25));
        var curve=RoadCurve.line(a.position(),b.position());
        var edge=new RoadGraph.Edge(UUID.randomUUID(),player.getUUID(),a.id(),b.id(),curve.out(),curve.in(),CrossSection.TWO_LANE,6,RoadGraph.Structure.TUNNEL);
        var road=new RoadGraph.Segment(a,b,edge);var store=GraphStorage.in(level);
        var plan=EditorServer.candidate(player,store,SpatialRoads.Geometry.of(road));
        EditorServer.finish(player,plan,store,new CompoundTag());
        try{
            var geometry=store.spatial.get(edge.id());
            h.assertTrue(level.getBlockState(new BlockPos(x+10,y+7,z)).isAir(),"the fractional roof must clear its intersecting full voxel");
            h.assertTrue(level.getBlockState(new BlockPos(x+10,coverY,z)).is(Blocks.STONE),"the first untouched overburden voxel must remain intact");
            var mesh=store.spatial.boundary(level,geometry);var seam=seal(mesh.faces());
            double area=seam.stream().filter(f->atX(f,x+8)).mapToDouble(TunnelRoofContactWorldTests::area).sum();
            h.assertTrue(Math.abs(area-(edge.profile().width()+2*RoadCut.LINING)*.75)<1e-6,
                    "the overburden edge inside the tunnel roof must be sealed across its complete width");
            h.assertTrue(seam.stream().allMatch(f->f.material().equals("minecraft:stone")),"roof contacts must use the intact cover material");
            h.assertTrue(store.spatial.boundary(level,geometry)==mesh,"unchanged terrain must reuse the same cached contact mesh");
            var preview=ContinuousCollision.preview(level,geometry.ribbon(),edge.profile(),edge.structure(),edge.leftBoundary(),edge.rightBoundary(),geometry.segment().edge().excavation(),edge.id());
            h.assertTrue(Math.abs(seal(preview).stream().filter(f->atX(f,x+8)).mapToDouble(TunnelRoofContactWorldTests::area).sum()-area)<1e-6,
                    "the boundary preview must show the same contact for an existing tunnel");
            for(var state:List.of(Blocks.AIR.defaultBlockState(),Blocks.OAK_LEAVES.defaultBlockState(),Blocks.WATER.defaultBlockState(),RoadCollisionBlocks.FLAT.get().defaultBlockState())){
                setCover(level,x,coverY,z,state);
                var updated=store.spatial.boundary(level,geometry);
                h.assertTrue(updated!=mesh,"overburden block changes must invalidate the cached roof contact");
                h.assertTrue(seal(updated.faces()).isEmpty(),"air, foliage, fluids and SR collision plates must not become hanging soil: "+state);
                mesh=updated;
            }
            setCover(level,x,coverY,z,Blocks.GRASS_BLOCK.defaultBlockState());
            var restored=seal(store.spatial.boundary(level,geometry).faces());
            h.assertTrue(!restored.isEmpty()&&restored.stream().allMatch(f->f.material().equals("minecraft:dirt")),"restoring intact grass must restore soil sides without vertical grass-top texture");
            h.assertTrue(level.getBlockState(new BlockPos(x+10,y+7,z)).isAir(),"derived contact generation must not write replacement terrain blocks");
        }finally{
            var undo=store.history.pending(player.getUUID(),true);
            EditorServer.applyChange(player,store,store.graph.revision(),undo,EditorServer.validateChange(player,store,undo));
            store.history.applied(player.getUUID(),true);EditorServer.checkpoint(player,undo);
        }
        h.succeed();
    }
    private static void setCover(ServerLevel level,int x,int y,int z,BlockState state){
        for(int dx=8;dx<=20;dx++)for(int dz=-9;dz<=9;dz++)
            level.setBlockAndUpdate(new BlockPos(x+dx,y,z+dz),state);
    }
    private static List<BoundaryMesh.Face> seal(List<BoundaryMesh.Face> faces){return faces.stream().filter(f->f.side()==0&&f.endCap()).toList();}
    private static boolean atX(BoundaryMesh.Face f,double x){return Math.abs(f.a().x()-x)<1e-7&&Math.abs(f.b().x()-x)<1e-7&&Math.abs(f.c().x()-x)<1e-7;}
    private static double area(BoundaryMesh.Face f){
        var u=f.b().sub(f.a());var v=f.c().sub(f.a());
        return .5*Math.sqrt(Math.pow(u.y()*v.z()-u.z()*v.y(),2)+Math.pow(u.z()*v.x()-u.x()*v.z(),2)+Math.pow(u.x()*v.y()-u.y()*v.x(),2));
    }
    private TunnelRoofContactWorldTests(){}
}
