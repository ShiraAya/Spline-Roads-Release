package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.gametest.*;

@GameTestHolder("splineroads")
@PrefixGameTestTemplate(false)
public final class ExcavationWorldTests {
    @GameTest(template="flat_plot",timeoutTicks=400)
    public static void curvedTunnelLiningAndRailLighting(GameTestHelper h){
        var level=h.getLevel();var origin=h.absolutePos(new BlockPos(0,22,0)).offset(8100,0,-8140);
        var player=net.minecraftforge.common.util.FakePlayerFactory.get(level,new com.mojang.authlib.GameProfile(UUID.randomUUID(),"TunnelEditor"));
        double x=origin.getX()+.5,y=origin.getY(),z=origin.getZ()+.5;
        player.moveTo(x,y,z);var store=GraphStorage.in(level);
        for(boolean railway:List.of(false,true)){
            var base=JunctionWorldTests.street(player.getUUID(),x,y,z,x+44,y,z);var e=base.edge();
            var track=railway?new RoadGraph.RailPath(List.of("test-track"),List.of(base.start().position(),base.end().position())):RoadGraph.RailPath.NONE;
            var mode=railway?RoadGraph.Structure.ROUND_TUNNEL:RoadGraph.Structure.ARCH_TUNNEL;
            var road=new RoadGraph.Segment(base.start(),base.end(),new RoadGraph.Edge(e.id(),e.owner(),e.start(),e.end(),e.out(),e.in(),e.profile(),6,mode,track));
            for(long chunk:SpatialRoads.Geometry.of(road).chunks())level.getChunk(net.minecraft.world.level.ChunkPos.getX(chunk),net.minecraft.world.level.ChunkPos.getZ(chunk));
            var candidate=EditorServer.candidate(player,store,SpatialRoads.Geometry.of(road));
            var shaped=candidate.change().after().get(0);var geom=SpatialRoads.Geometry.of(shaped);
            var mid=geom.fixtures().stream().filter(f->f.startRight()!=null&&Math.abs(f.startRight().y())>.01&&f.surface()==RoadFixtures.Surface.CONCRETE).count();
            h.assertTrue(mid>0,"洞顶缺少倾斜的分片");
            var lamps=geom.fixtures().stream().filter(f->f.surface()==RoadFixtures.Surface.LAMP).toList();
            h.assertTrue(lamps.size()==(railway?6:88),"44 米公路隧道有双侧连续灯带，铁路有三对灯");
            var changes=candidate.change().deltas().stream().filter(d->d.after().block().is(Blocks.LIGHT)).toList();
            h.assertTrue(railway?changes.size()==lamps.size():changes.size()>lamps.size(),"实际光源应覆盖铁路灯具或公路灯带和车道");
            EditorServer.finish(player,candidate,store,new CompoundTag());
            for(var light:changes)h.assertTrue(level.getBlockState(light.pos()).getLightEmission(level,light.pos())==15,"隧道灯缺少世界亮度");
            var undo=store.history.pending(player.getUUID(),true);
            EditorServer.applyChange(player,store,store.graph.revision(),undo,EditorServer.validateChange(player,store,undo));EditorServer.checkpoint(player,undo);
            for(var light:changes)h.assertTrue(level.getBlockState(light.pos()).equals(light.before().block()),"撤销未恢复照明位置");
        }
        h.succeed();
    }
    @GameTest(template="flat_plot",timeoutTicks=400)
    public static void boxAndArchLightTheDrivingSurface(GameTestHelper h){
        var level=h.getLevel();var origin=h.absolutePos(new BlockPos(0,26,0)).offset(4600,0,-9620);
        var player=net.minecraftforge.common.util.FakePlayerFactory.get(level,new com.mojang.authlib.GameProfile(UUID.randomUUID(),"TunnelLightTest"));
        var store=GraphStorage.in(level);
        var samples=new ArrayList<BlockPos>();var forced=new HashSet<Long>();
        for(var shape:List.of(RoadGraph.Structure.TUNNEL,RoadGraph.Structure.ARCH_TUNNEL)){
            double x=origin.getX()+.5,y=origin.getY()+.25,z=origin.getZ()+.5+(shape==RoadGraph.Structure.TUNNEL?0:30);
            player.moveTo(x,y,z);
            var base=JunctionWorldTests.street(player.getUUID(),x,y,z,x+39,y,z);var edge=base.edge();
            var road=new RoadGraph.Segment(base.start(),base.end(),new RoadGraph.Edge(edge.id(),edge.owner(),edge.start(),edge.end(),
                    edge.out(),edge.in(),edge.profile(),8,shape));
            for(long key:SpatialRoads.Geometry.of(road).chunks()){
                int cx=net.minecraft.world.level.ChunkPos.getX(key),cz=net.minecraft.world.level.ChunkPos.getZ(key);
                if(level.setChunkForced(cx,cz,true))forced.add(key);
                level.getChunk(cx,cz);
            }
            var plan=EditorServer.candidate(player,store,SpatialRoads.Geometry.of(road));
            EditorServer.finish(player,plan,store,new CompoundTag());
            for(int d=4;d<=35;d++)for(int across=-4;across<=4;across++){
                samples.add(BlockPos.containing(x+d,y+.04,z+across));
                samples.add(BlockPos.containing(x+d,y+1,z+across));
            }
        }
        h.succeedWhen(()->{
            int min=samples.stream().mapToInt(pos->level.getBrightness(net.minecraft.world.level.LightLayer.BLOCK,pos)).min().orElseThrow();
            h.assertTrue(min>=8,"箱形与拱形隧道路面及车道上方的最暗方块亮度为 "+min);
            for(int i=0;i<2;i++){
                var undo=store.history.pending(player.getUUID(),true);
                EditorServer.applyChange(player,store,store.graph.revision(),undo,EditorServer.validateChange(player,store,undo));
                store.history.applied(player.getUUID(),true);
                EditorServer.checkpoint(player,undo);
            }
            for(long key:forced)level.setChunkForced(net.minecraft.world.level.ChunkPos.getX(key),net.minecraft.world.level.ChunkPos.getZ(key),false);
        });
    }
    @GameTest(template="slope_plot",timeoutTicks=300)
    public static void cutUsesConnectedSoilAndRetainsOverhead(GameTestHelper h){
        var level=h.getLevel();var origin=h.absolutePos(new BlockPos(0,0,0)).offset(8192,0,8192);
        int ox=origin.getX(),oz=origin.getZ(),y=level.getMinBuildHeight()+51;
        for(int x=-8;x<=60;x+=8)for(int z=-8;z<=8;z+=8)level.getChunk((ox+x)>>4,(oz+z)>>4);
        var pos=new BlockPos.MutableBlockPos();
        for(int x=-4;x<=52;x++)for(int z=-8;z<=8;z++)for(int dy=0;dy<=12;dy++){
            boolean soil=x>=0&&(x<23?z<=-1&&dy<4:dy<11);
            level.setBlock(pos.set(ox+x,y+dy,oz+z),soil?Blocks.STONE.defaultBlockState():Blocks.AIR.defaultBlockState(),2);
        }
        var sign=new BlockPos(ox+8,y+10,oz+1);var obstruction=new BlockPos(ox+8,y+5,oz+1);
        level.setBlock(sign,Blocks.BRICKS.defaultBlockState(),2);level.setBlock(obstruction,Blocks.GOLD_BLOCK.defaultBlockState(),2);
        var p=net.minecraftforge.common.util.FakePlayerFactory.get(level,new com.mojang.authlib.GameProfile(UUID.randomUUID(),"CutPlanner"));
        p.moveTo(ox+.5,y,oz+.5);var store=GraphStorage.in(level);
        var base=JunctionWorldTests.street(p.getUUID(),ox+.5,y,oz+.5,ox+46.5,y,oz+.5);var e=base.edge();
        var road=new RoadGraph.Segment(base.start(),base.end(),new RoadGraph.Edge(e.id(),e.owner(),e.start(),e.end(),e.out(),e.in(),e.profile(),5,RoadGraph.Structure.EXCAVATION));
        var preview=EditorServer.candidate(p,store,SpatialRoads.Geometry.of(road));var spans=preview.change().after().get(0).edge().excavation().spans();
        var shallow=spans.stream().filter(s->s.from()==8).findFirst().orElseThrow();
        var deep=spans.stream().filter(s->s.from()==32).findFirst().orElseThrow();
        h.assertTrue(!shallow.roof()&&shallow.clearance()==6&&shallow.left()>=4.5&&shallow.right()==0,"浅路堑的开挖高度和单侧挡墙错误");
        h.assertTrue(deep.roof()&&deep.clearance()==6,"深埋段没有盖顶");
        for(var mode:List.of(RoadGraph.Structure.OPEN_CUT,RoadGraph.Structure.TUNNEL)){
            var alternate=new RoadGraph.Segment(base.start(),base.end(),new RoadGraph.Edge(e.id(),e.owner(),e.start(),e.end(),e.out(),e.in(),e.profile(),5,mode));
            var fixed=EditorServer.candidate(p,store,SpatialRoads.Geometry.of(alternate)).change().after().get(0);
            h.assertTrue(!fixed.edge().excavation().spans().isEmpty()&&fixed.edge().excavation().spans().stream().allMatch(s->s.roof()==(mode==RoadGraph.Structure.TUNNEL)),"手动明挖与隧道必须覆盖整段，包括浅埋和深埋");
        }
        var edited=preview.change().deltas().stream().map(TerrainEdits.Delta::pos).collect(java.util.stream.Collectors.toSet());
        h.assertTrue(edited.contains(obstruction)&&!edited.contains(sign)&&!edited.contains(new BlockPos(ox+32,y+9,oz)),"截面外建筑或顶上覆土被误加入差量");
        h.assertTrue(level.getBlockState(obstruction).is(Blocks.GOLD_BLOCK),"预览写入了世界");
        var altered=new BlockPos(ox+8,y+6,oz-2);
        for(int up=0;up<2;up++)level.setBlock(altered.above(up),Blocks.STONE.defaultBlockState(),2);
        try{EditorServer.finish(p,preview,store,new CompoundTag());throw new AssertionError("过期的明挖预览被提交");}
        catch(IllegalStateException expected){h.assertTrue(expected.getMessage().contains("开挖地形"),"未按原土覆盖重新检测");}
        for(int up=0;up<2;up++)level.setBlock(altered.above(up),Blocks.AIR.defaultBlockState(),2);
        preview=EditorServer.candidate(p,store,SpatialRoads.Geometry.of(road));
        EditorServer.finish(p,preview,store,new CompoundTag());
        h.assertTrue(com.sora.splineroads.RoadCollisionBlocks.terrain(level,obstruction).isAir()&&level.getBlockState(sign).is(Blocks.BRICKS)&&level.getBlockState(new BlockPos(ox+32,y+9,oz)).is(Blocks.STONE),"建成后的方块边界错误");
        var saved=GraphStorage.read(store.save(new CompoundTag()));h.assertTrue(saved.graph.segment(e.id()).edge().excavation().spans().equals(spans),"存档重进后挖方区间改变");
        var undo=store.history.pending(p.getUUID(),true);EditorServer.applyChange(p,store,store.graph.revision(),undo,EditorServer.validateChange(p,store,undo));EditorServer.checkpoint(p,undo);
        h.assertTrue(level.getBlockState(obstruction).is(Blocks.GOLD_BLOCK)&&level.getBlockState(new BlockPos(ox+32,y+6,oz)).is(Blocks.STONE),"撤销未恢复开挖方块");h.succeed();
    }
}
