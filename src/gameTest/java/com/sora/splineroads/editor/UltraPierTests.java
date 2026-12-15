package com.sora.splineroads.editor;

import com.mojang.authlib.GameProfile;
import com.sora.splineroads.HandPaving;
import com.sora.splineroads.ParkingFloor;
import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.gametest.*;

/** The surveyed soil still exists in the level. Only the replacement receipt contains the final cuts. */
@GameTestHolder("splineroads")
@PrefixGameTestTemplate(false)
public final class UltraPierTests {
    private static RoadGraph.Segment beam(UUID owner,UUID group,int index,Point3 start,Point3 end){
        var a=new RoadGraph.Node(UUID.randomUUID(),start);
        var b=new RoadGraph.Node(UUID.randomUUID(),end);
        var line=RoadCurve.line(start,end);
        var profile=CrossSection.TWO_LANE.withLighting(StreetLights.Config.OFF);
        var piece=new InterchangeLayout.Piece(group,InterchangeLayout.Style.STACK,index,"主路 "+(index+1),
                List.of(new InterchangeLayout.Knot(start,profile.width()),new InterchangeLayout.Knot(end,profile.width())));
        var edge=new RoadGraph.Edge(UUID.randomUUID(),owner,a.id(),b.id(),line.out(),line.in(),
                profile,3,RoadGraph.Structure.AUTO).withInterchange(piece);
        return new RoadGraph.Segment(a,b,edge);
    }

    private static void put(ServerLevel level,Map<BlockPos,TerrainEdits.State> saved,BlockPos pos,TerrainEdits.State state){
        saved.computeIfAbsent(pos,p->TerrainEdits.State.raw(level,p));
        state.install(level,pos);
    }

    @GameTest(template="flat_plot",batch="ultra_final_foundations",timeoutTicks=300)
    public static void finalCutLowersOnlySafeBearings(GameTestHelper h){
        var level=h.getLevel();
        var store=GraphStorage.in(level);
        var player=FakePlayerFactory.get(level,new GameProfile(UUID.randomUUID(),"UltraPiers"));
        player.setGameMode(GameType.CREATIVE);
        var group=UUID.randomUUID();
        // Keep the temporary through-hole away from the test structure and all other fixtures.
        var o=h.absolutePos(BlockPos.ZERO).offset(1824,0,-1344).atY(level.getMinBuildHeight()+10);
        var base=new Point3(o.getX(),o.getY(),o.getZ());
        var road=beam(player.getUUID(),group,0,base.add(new Point3(0,15,0)),base.add(new Point3(160,15,0)));
        var crossing=beam(player.getUUID(),group,1,base.add(new Point3(50,1,-12)),base.add(new Point3(50,1,12)));
        var piers=new ArrayList<BridgePiers.Pier>();
        for(int x:new int[]{10,30,50,70,90,110,130,150})
            piers.add(new BridgePiers.Pier(x,base.add(new Point3(x,15-RoadEnvelope.THICKNESS,0)),base.y()+5,0,1,1,true));
        var layout=new BridgePiers.Layout(true,piers,List.of(new BridgePiers.Span(0,160,true,true)),3,166);
        var upper=new RoadGraph.Segment(road.start(),road.end(),road.edge().withSupports(layout));
        var roads=List.of(upper,crossing);
        for(long key:ConstructionJobs.chunks(level.getWorldBorder(),List.of(),roads))
            level.getChunk(ChunkPos.getX(key),ChunkPos.getZ(key));
        var previous=new LinkedHashMap<BlockPos,TerrainEdits.State>();
        var parking=new LinkedHashMap<BlockPos,TerrainEdits.State>();
        var edits=new ArrayList<TerrainEdits.Delta>();
        var stone=new TerrainEdits.State(Blocks.STONE.defaultBlockState(),null);
        try{
            for(var pier:piers){
                int station=(int)pier.station();
                // Soil banks with sloping shoulders and a five-block crest.
                for(int dx=-4;dx<4;dx++)for(int dz=-4;dz<4;dz++){
                    int radius=Math.max(Math.max(dx,-dx-1),Math.max(dz,-dz-1));
                    for(int y=0;y<5-radius;y++)put(level,previous,o.offset(station+dx,y,dz),TerrainEdits.FILL);
                }
                for(var cell:BridgeFoundations.foundationCells(pier.soffit(),1.5,0,1)){
                    var at=new BlockPos(cell.x(),o.getY(),cell.z());
                    if(station==30){
                        for(int y=level.getMinBuildHeight();y<at.getY();y++)
                            put(level,previous,at.atY(y),TerrainEdits.AIR);
                    }else if(station==110){
                        // Staggered ledges have no common bearing until the continuous layer at -4.
                        int ledge=cell.x()<o.getX()+station?1:2;
                        for(int depth=1;depth<=4;depth++)
                            put(level,previous,at.below(depth),depth==ledge||depth==4?stone:TerrainEdits.AIR);
                    }else if(station==130||station==150){
                        // One occupied corner above a usable bearing blocks the entire new post.
                        put(level,previous,at.below(2),stone);
                        if(at.equals(o.offset(station,0,0))){
                            var block=station==130?HandPaving.stop(ParkingLayout.Stop.CENTRE,Direction.WEST)
                                    :HandPaving.floor(ParkingFloor.Finish.ASPHALT);
                            parking.put(at.below(),new TerrainEdits.State(block,null));
                        }
                        put(level,previous,at.below(),parking.getOrDefault(at.below(),TerrainEdits.AIR));
                    }else put(level,previous,at.below(),stone);
                    if(station==70)continue; // untouched bearing
                    if(station==90){
                        put(level,previous,at.above(),TerrainEdits.AIR);
                        edits.add(new TerrainEdits.Delta(at.above(),TerrainEdits.AIR,TerrainEdits.FILL));
                    }
                    for(int y=station==90?2:0;y<5;y++)
                        edits.add(new TerrainEdits.Delta(at.above(y),TerrainEdits.FILL,TerrainEdits.AIR));
                }
            }
            var ledger=new TerrainEdits.Ownership(Map.of(crossing.edge().id(),List.copyOf(edits)));
            var change=new EditHistory.Change(UUID.randomUUID(),List.of(),roads,TerrainEdits.Ownership.EMPTY,ledger,TerrainEdits.Ownership.EMPTY);
            var geometry=roads.stream().map(SpatialRoads.Geometry::of).toList();
            long revision=store.graph.revision();
            TerrainEdits.verify(player,change.deltas());
            var settled=InterchangeFoundations.settle(level,store,change,geometry);
            h.assertTrue(settled.id().equals(change.id())&&settled.before().equals(change.before())&&settled.next().equals(ledger)
                    &&settled.after().size()==2&&settled.after().get(1).equals(crossing),"下探改变了施工回执或下层道路");
            var result=settled.after().get(0);
            var expected=new ArrayList<BridgePiers.Pier>();
            for(int i:new int[]{0,3,4,5}){
                var p=piers.get(i);
                int floor=switch(i){case 4->2;case 5->-3;default->0;};
                expected.add(i==3?p:new BridgePiers.Pier(p.station(),p.soffit(),base.y()+floor,0,1,1,true));
            }
            var exact=new BridgePiers.Layout(true,expected,layout.spans(),layout.offset(),layout.runLength());
            h.assertTrue(result.equals(new RoadGraph.Segment(upper.start(),upper.end(),upper.edge().withSupports(exact))),
                    "墩基应原位下探至共同岩层或回填面，仅略过无底、穿越车道和停车设施的墩 "+result.edge().supports().piers());
            var fixed=settled.after().stream().map(SpatialRoads.Geometry::of).toList();
            BridgeFoundations.verify(level,settled,fixed);
            h.assertTrue(InterchangeFoundations.settle(level,store,settled,fixed).equals(settled),"重复勘察改变了已稳定的墩基");
            h.assertTrue(parking.size()==2,"停车设施未设置在墩基范围内");
            parking.forEach((pos,state)->h.assertTrue(TerrainEdits.State.raw(level,pos).equals(state)
                    &&!settled.next().positions().containsKey(pos),"下探破坏或计划改写停车设施 "+pos.toShortString()));
            h.assertTrue(store.graph.revision()==revision,"预检改写了路网");
            TerrainEdits.verify(player,settled.deltas());
            var changed=edits.get(0).pos();
            put(level,previous,changed,new TerrainEdits.State(Blocks.GOLD_BLOCK.defaultBlockState(),null));
            try{TerrainEdits.verify(player,settled.deltas());h.fail("外部修改未阻止过期挖填");}
            catch(IllegalStateException ex){
                h.assertTrue(ex.getMessage().contains(changed.toShortString())&&level.getBlockState(changed).is(Blocks.GOLD_BLOCK),
                        "外部修改被覆盖或错误定位");
            }
        }finally{
            previous.forEach((pos,state)->state.install(level,pos));
        }
        h.succeed();
    }

    @GameTest(template="flat_plot",batch="ultra_final_foundations",timeoutTicks=100)
    public static void sharedCutRechecksLiveTerrain(GameTestHelper h){
        var level=h.getLevel();
        var pos=h.absolutePos(BlockPos.ZERO).offset(1824,0,-1408).atY(level.getMaxBuildHeight()-80);
        level.getChunkAt(pos);
        var live=TerrainEdits.State.raw(level,pos);
        h.assertTrue(live.equals(TerrainEdits.AIR),"共享挖方测试位置被占用");
        var cut=new TerrainEdits.Delta(pos,TerrainEdits.FILL,TerrainEdits.AIR);
        var shared=new TerrainEdits.Ownership(Map.of(UUID.randomUUID(),List.of(cut),UUID.randomUUID(),List.of(cut)));
        var next=new TerrainEdits.Ownership(Map.of(UUID.randomUUID(),List.of(cut)));
        var change=new EditHistory.Change(UUID.randomUUID(),List.of(),List.of(),TerrainEdits.Ownership.EMPTY,next,shared);
        h.assertTrue(change.deltas().isEmpty(),"重复所有权不应产生实际挖方");
        var owners=shared.positions();
        h.assertTrue(TerrainEdits.originalAt(owners,pos,live).equals(TerrainEdits.FILL),"共享挖方未还原原始土层");
        var gold=new TerrainEdits.State(Blocks.GOLD_BLOCK.defaultBlockState(),null);
        try{
            gold.install(level,pos);
            var modified=TerrainEdits.State.at(level,pos);
            h.assertTrue(TerrainEdits.originalAt(Map.of(),pos,modified).equals(gold),"无主方块应使用当前值");
            try{TerrainEdits.originalAt(owners,pos,modified);h.fail("共享挖方遗漏了外部修改");}
            catch(IllegalStateException ex){
                h.assertTrue(ex.getMessage().contains(pos.toShortString())&&TerrainEdits.State.raw(level,pos).equals(gold),
                        "共享地形的外部修改被覆盖或错误定位");
            }
        }finally{
            live.install(level,pos);
        }
        h.succeed();
    }
    private UltraPierTests(){}
}
