package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;

/** Daylight render of a noisy one-sided survey, a fractional verge, and an exposed tunnel wall. */
final class TerrainBoundaryViews {
    record View(String label,UUID road,double x,double y,double z,float yaw,float pitch){
        void camera(Minecraft mc){
            var server=mc.getSingleplayerServer();var id=mc.player.getUUID();
            server.execute(()->server.getPlayerList().getPlayer(id).teleportTo(server.overworld(),x,y,z,yaw,pitch));
        }
        boolean ready(Minecraft mc){
            return !ContinuousCollision.fixtures(mc.level,road).isEmpty() ||
                    !ContinuousCollision.boundary(mc.level,road).isEmpty();
        }
    }
    static List<View> build(ServerPlayer player){
        var level=player.serverLevel();var store=GraphStorage.in(level);
        level.setDayTime(6000);level.setWeatherParameters(60000,0,false,false);
        var origin=level.getSharedSpawnPos();
        // Match the flat world's actual topsoil, including worlds with a high spawn marker.
        level.getChunk((origin.getX()+2)>>4,(origin.getZ()+96)>>4);
        var floor=level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE,origin.getX()+2,origin.getZ()+96);
        var views=new ArrayList<View>();
        int x=origin.getX()-22;
        for(int scene=0;scene<3;scene++){
            int z=origin.getZ()+96+scene*24;
            var type=switch(scene){case 0->RoadGraph.Structure.AUTO;case 1->RoadGraph.Structure.GROUND;default->RoadGraph.Structure.ARCH_TUNNEL;};
            int length=scene==0?70:40, dz=scene==0?0:7;
            double height=floor+(scene==1?.25:0);
            var line=JunctionWorldTests.street(player.getUUID(),x+.5,height,z+.5,x+length+.5,height,z+dz+.5);
            var e=line.edge();
            var road=new RoadGraph.Segment(line.start(),line.end(),new RoadGraph.Edge(e.id(),e.owner(),e.start(),e.end(),e.out(),e.in(),e.profile(),6,type));
            for(int cx=(x-8)>>4;cx<=(x+length+8)>>4;cx++)for(int cz=(z-8)>>4;cz<=(z+dz+14)>>4;cz++)level.getChunk(cx,cz);
            var pos=new BlockPos.MutableBlockPos();
            for(int i=-1;i<=length+1;i++)for(int j=-7;j<=dz+14;j++){
                double axis=.5+(double)dz*i/length;
                int top=floor;
                if(scene==0&&i>=8&&i<29&&j>0&&(i-8)%5<4)top-=2;
                if(scene==0&&i>=36&&i<55&&j>=3&&(i-36)%5<4)top+=3;
                if(scene==1&&j==(int)Math.floor(axis+4.5))top--;
                if(scene==2&&j>=axis+3.3)top+=4;
                for(int y=Math.min(floor-2,top-1);y<Math.max(floor,top);y++){
                    var block=y>=top?Blocks.AIR:y==top-1?Blocks.GRASS_BLOCK:Blocks.DIRT;
                    level.setBlock(pos.set(x+i,y,z+j),block.defaultBlockState(),2);
                }
            }
            var candidate=EditorServer.candidate(player,store,SpatialRoads.Geometry.of(road));
            EditorServer.finish(player,candidate,store,new CompoundTag());
            if(scene==0){
                views.add(new View("auto-rail-and-cut",e.id(),x+24.5,floor+11,z+20,-139,24));
            }else{
                var mesh=ContinuousCollision.boundary(level,e.id());
                if(mesh.stream().noneMatch(f->f.side()==1&&f.material().equals("minecraft:grass_block")))
                    throw new IllegalStateException("No grass-to-road connection in scene "+scene);
                if(scene==1)views.add(new View("level-verge",e.id(),x+7.5,floor+4.2,z+9.4,-95,20));
                else views.add(new View("grass-at-tunnel-wall",e.id(),x+5.5,floor+8,z+15,-119,17));
            }
        }
        return List.copyOf(views);
    }
    private TerrainBoundaryViews(){}
}
