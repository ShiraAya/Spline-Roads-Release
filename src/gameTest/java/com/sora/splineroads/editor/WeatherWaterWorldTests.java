package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraftforge.gametest.*;

@GameTestHolder("splineroads")
@PrefixGameTestTemplate(false)
public final class WeatherWaterWorldTests {
    @GameTest(template="flat_plot",timeoutTicks=300)
    public static void submergedPortalLightsRespectTheWaterSeal(GameTestHelper h){
        var level=h.getLevel();
        var start=h.absolutePos(new BlockPos(0,50,0)).offset(6020,0,-10800);
        var player=net.minecraftforge.common.util.FakePlayerFactory.get(level,new com.mojang.authlib.GameProfile(UUID.randomUUID(),"SubmergedPortal"));
        int x=start.getX(),y=start.getY(),z=start.getZ();
        player.moveTo(x,y,z);
        for(int dx=-2;dx<=5;dx++)for(int dz=-12;dz<=12;dz++)for(int dy=0;dy<=8;dy++)
            level.setBlock(start.offset(dx,dy,dz),Blocks.WATER.defaultBlockState(),2);
        var store=GraphStorage.in(level);
        var base=JunctionWorldTests.street(player.getUUID(),x,y,z,x+18,y,z);
        var e=base.edge();
        var road=new RoadGraph.Segment(base.start(),base.end(),new RoadGraph.Edge(e.id(),e.owner(),e.start(),e.end(),
                e.out(),e.in(),e.profile(),6,RoadGraph.Structure.TUNNEL));
        for(long key:SpatialRoads.Geometry.of(road).chunks())level.getChunk(ChunkPos.getX(key),ChunkPos.getZ(key));
        var plan=EditorServer.candidate(player,store,SpatialRoads.Geometry.of(road));
        EditorServer.finish(player,plan,store,new CompoundTag());
        int sealedHeads=0;
        for(var delta:plan.change().deltas()){
            var at=delta.pos();
            if(at.getX()!=x||at.getY()!=y+4)continue;
            var exterior=at.west();
            if(!level.getFluidState(exterior).isSource())continue;
            h.assertTrue(level.getBlockState(at).is(com.sora.splineroads.RoadCollisionBlocks.DRY_LINING.get()),
                    "inward light sources must preserve the wet portal seal at "+at);
            level.getFluidState(exterior).tick(level,exterior);
            h.assertTrue(level.getFluidState(at).isEmpty(),"water passed through the submerged portal");
            sealedHeads++;
        }
        h.assertTrue(sealedHeads>=2,"submerged lamp-height portal was not exercised");
        var undo=store.history.pending(player.getUUID(),true);
        EditorServer.applyChange(player,store,store.graph.revision(),undo,EditorServer.validateChange(player,store,undo));
        EditorServer.checkpoint(player,undo);h.succeed();
    }

    @GameTest(template="flat_plot",timeoutTicks=400)
    public static void immersedTunnelsAndBridgeShelter(GameTestHelper h){
        var level=h.getLevel();
        var pos=h.absolutePos(new BlockPos(0,72,0)).offset(5900,0,-10800);
        var player=net.minecraftforge.common.util.FakePlayerFactory.get(level,new com.mojang.authlib.GameProfile(UUID.randomUUID(),"WetRoadTest"));
        int x=pos.getX(),y=pos.getY(),z=pos.getZ();
        player.moveTo(x+.5,y+4,z+.5);
        for(int i=-2;i<=4;i++)for(int k=-2;k<=3;k++)level.getChunk((x>>4)+i,(z>>4)+k);
        // One oblique axis makes both shell and pier sides cut across partial vanilla fluid voxels.
        for(int i=-8;i<=44;i++)for(int k=-10;k<=24;k++){
            level.setBlock(pos.offset(i,-1,k),Blocks.STONE.defaultBlockState(),2);
            for(int dy=0;dy<=3;dy++)level.setBlock(pos.offset(i,dy,k),Blocks.WATER.defaultBlockState(),2);
        }
        var store=GraphStorage.in(level);float originalRain=level.getRainLevel(1);
        try{
            level.setRainLevel(1);
            for(var type:List.of(RoadGraph.Structure.TUNNEL,RoadGraph.Structure.ARCH_TUNNEL,RoadGraph.Structure.ELEVATED)){
                boolean bridge=type==RoadGraph.Structure.ELEVATED;
                double deck=y+(bridge?8:0);
                var raw=JunctionWorldTests.street(player.getUUID(),x+.5,deck,z+.5,x+36.5,deck,z+14.5);
                var e=raw.edge();
                var road=new RoadGraph.Segment(raw.start(),raw.end(),new RoadGraph.Edge(e.id(),e.owner(),e.start(),e.end(),e.out(),e.in(),e.profile(),6,type));
                for(long key:SpatialRoads.Geometry.of(road).chunks())level.getChunk(ChunkPos.getX(key),ChunkPos.getZ(key));
                var preview=EditorServer.candidate(player,store,SpatialRoads.Geometry.of(road));
                var authored=preview.change().after().get(0);
                var center=pos.offset(18,bridge?5:3,7);
                h.assertTrue(level.getHeight(Heightmap.Types.MOTION_BLOCKING,center.getX(),center.getZ())==y+4,"preview changed the rain column");
                EditorServer.finish(player,preview,store,new CompoundTag());
                int roof=level.getHeight(Heightmap.Types.MOTION_BLOCKING,center.getX(),center.getZ());
                h.assertTrue(roof>=deck+(bridge?0:6)&&!level.isRainingAt(center),type+" failed to shelter the road/river "+roof);
                h.assertTrue(level.isRainingAt(center.atY(roof+1))&&level.isRainingAt(pos.offset(16,6,-9)),"roof suppressed exposed rain");
                if(bridge){
                    h.assertTrue(!authored.edge().supports().piers().isEmpty(),"missing wet bearing");
                    var wetted=new HashSet<BlockPos>();
                    for(var piece:authored.edge().supports().piers().get(0).parts())for(var face:piece.collision()){
                        var cells=new HashSet<Footprint.Cell>();Footprint.visit(new Footprint.Triangle(face.a(),face.b(),face.c()),cells,16384);
                        for(var cell:cells){
                            var heights=face.heights(cell.x(),cell.z(),cell.x()+1,cell.z()+1);
                            if(heights!=null&&heights[0]-face.thickness()<y+4&&heights[1]>y+3)
                                wetted.add(new BlockPos(cell.x(),y+3,cell.z()));
                        }
                    }
                    h.assertTrue(!wetted.isEmpty()&&wetted.stream().allMatch(at->level.getFluidState(at).isSource()),"the river was drained around a pier");
                }else{
                    double half=authored.edge().profile().width()/2;
                    var path=authored.ribbon();
                    for(int m=6;m<=30;m++)for(int side:new int[]{-1,1}){
                        var station=path.station(m);var edge=station.at(half*side);
                        var exterior=BlockPos.containing(edge.x()+side*1.61*station.rightX(),y+3,edge.z()+side*1.61*station.rightZ());
                        h.assertTrue(level.getFluidState(exterior).isSource(),"dry notch along "+type+" exterior "+exterior);
                        var interior=station.at((half-.15)*side);
                        h.assertTrue(level.getFluidState(BlockPos.containing(interior.x(),y+3,interior.z())).isEmpty(),"flooded travel lane");
                    }
                    int seals=0;
                    for(var delta:preview.change().deltas())if(level.getBlockState(delta.pos()).is(com.sora.splineroads.RoadCollisionBlocks.DRY_LINING.get())){
                        for(var direction:net.minecraft.core.Direction.values()){
                            var at=delta.pos().relative(direction);var fluid=level.getFluidState(at);
                            if(fluid.isSource())fluid.tick(level,at);
                        }
                        h.assertTrue(level.getFluidState(delta.pos()).isEmpty(),"water crossed the lining after an adjacent fluid tick");seals++;
                    }
                    h.assertTrue(seals>0,"missing wet/dry interface");
                }
                var undo=store.history.pending(player.getUUID(),true);
                EditorServer.applyChange(player,store,store.graph.revision(),undo,EditorServer.validateChange(player,store,undo));
                EditorServer.checkpoint(player,undo);
                h.assertTrue(level.getHeight(Heightmap.Types.MOTION_BLOCKING,center.getX(),center.getZ())==y+4&&level.isRainingAt(center.atY(y+4)),"removed roof still shelters the pond");
                h.assertTrue(level.getFluidState(center.atY(y+3)).isSource(),"rollback lost original water");
            }
        }finally{level.setRainLevel(originalRain);}
        h.succeed();
    }
}
