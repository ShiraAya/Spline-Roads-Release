package com.sora.splineroads.editor;

import com.antaurora.vettura.vehicle.physics.LevelVehicleWorld;
import com.antaurora.vettura.vehicle.physics.VehicleWorld;
import com.sora.splineroads.graph.*;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.gametest.*;

@GameTestHolder("sr_vehicle")
@PrefixGameTestTemplate(false)
public final class VetturaBoundaryTests {
    private record Site(ServerLevel level,int startX,int y,int seam){
        double wheelX(){return startX+4.5;}
        double wheelZ(){return seam-.375;}
        void row(int z,int height,Block block){
            for(int x=startX-1;x<=startX+9;x++)level.setBlockAndUpdate(new BlockPos(x,height,z),block.defaultBlockState());
        }
        void check(GameTestHelper h,boolean expected,double low,double high,String stage){
            var wheel=new VehicleWorld.Ground();var world=new LevelVehicleWorld(level,null);
            boolean contact=world.ground(wheelX(),wheelZ(),high,high+.15,low-.15,wheel)&&wheel.found;
            h.assertTrue(contact==expected&&(!contact||wheel.height>=low&&wheel.height<=high),stage+" Vettura 车轮结果 "+contact+" / "+wheel.height);
            double top=Double.NEGATIVE_INFINITY;
            int x=(int)Math.floor(wheelX()),z=(int)Math.floor(wheelZ());
            for(int blockY=(int)Math.floor(low)-1;blockY<=(int)Math.floor(high);blockY++){
                var point=new BlockPos(x,blockY,z);
                h.assertTrue(level.getBlockState(point).isAir(),stage+" 采样位置存在实体方块");
                var shape=ContinuousCollision.vehicleCell(level,point);
                top=Math.max(top,blockY+shape.max(Direction.Axis.Y,wheelZ()-z,wheelX()-x));
            }
            h.assertTrue(expected?top>=low&&top<=high:top==Double.NEGATIVE_INFINITY,stage+" 已发布的路面碰撞高度 "+top);
        }
    }

    @GameTest(template="flat_plot",timeoutTicks=200)
    public static void boundaryFollowsCoverAndMaterialAcrossChunkSeam(GameTestHelper h){
        var level=h.getLevel();var origin=h.absolutePos(BlockPos.ZERO);
        int x=((origin.getX()+21800)>>4)*16+3,seam=((origin.getZ()+16100)>>4)*16;
        var site=new Site(level,x,level.getMaxBuildHeight()-72,seam);
        // The shoulder is in the chunk before the seam. Its only initial ground contact is in the next chunk.
        var anchor=new BlockPos(x,site.y,seam);var ticket=new ChunkPos(anchor);
        level.getChunkSource().addRegionTicket(TicketType.PORTAL,ticket,2,anchor);
        for(int cx=(x-4)>>4;cx<=(x+13)>>4;cx++)for(int cz=(seam-16)>>4;cz<=seam>>4;cz++)level.getChunk(cx,cz);
        site.row(seam,site.y-2,Blocks.GRASS_BLOCK);
        double centerZ=seam-1.75-CrossSection.TWO_LANE.width()/2;
        var owner=UUID.randomUUID();var road=JunctionWorldTests.street(owner,x,site.y,centerZ,x+8,site.y,centerZ);
        var edge=road.edge();
        var boundary=new BoundaryMesh.Policy(BoundaryMesh.Mode.AUTO,4,2,"");
        var authored=new RoadGraph.Edge(edge.id(),owner,edge.start(),edge.end(),edge.out(),edge.in(),edge.profile(),5,
                RoadGraph.Structure.GROUND,RoadGraph.RailPath.NONE,boundary,boundary,false);
        var saved=new RoadGraph.Segment(road.start(),road.end(),authored);var store=GraphStorage.in(level);
        store.graph.replace(store.graph.revision(),List.of(),List.of(saved),owner);
        store.spatial.install(saved);
        double ground=site.y;
        h.startSequence()
                .thenExecuteAfter(3,()->{
                    site.check(h,true,ground-1.0,ground-.60,"初始跨区块边坡");
                    site.row(seam,site.y-1,Blocks.STONE_SLAB);
                })
                .thenExecuteAfter(3,()->{
                    site.check(h,false,ground-1.0,ground-.60,"半砖盖住接地点后");
                    site.row(seam,site.y-1,Blocks.AIR);
                })
                .thenExecuteAfter(3,()->{
                    site.check(h,true,ground-1.0,ground-.60,"移除半砖后");
                    // At road height AUTO bridges a bare dirt lip to the intact grass, spanning the empty column between them.
                    site.row(seam,site.y-1,Blocks.GRASS_BLOCK);
                    site.row(seam-2,site.y-1,Blocks.DIRT);
                })
                .thenExecuteAfter(3,()->{
                    site.check(h,true,ground-.01,ground+.01,"跨空隙接到原生草面");
                    site.row(seam,site.y-1,Blocks.STONE);
                })
                .thenExecuteAfter(3,()->{
                    site.check(h,false,ground-.01,ground+.01,"只替换地表材质后");
                    site.row(seam,site.y-1,Blocks.GRASS_BLOCK);
                })
                .thenExecuteAfter(3,()->{
                    site.check(h,true,ground-.01,ground+.01,"恢复草方块后");
                    level.getChunkSource().removeRegionTicket(TicketType.PORTAL,ticket,2,anchor);
                })
                .thenSucceed();
    }
    private VetturaBoundaryTests(){}
}
