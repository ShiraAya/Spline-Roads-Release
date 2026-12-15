package com.sora.splineroads.editor;

import com.mojang.authlib.GameProfile;
import com.sora.splineroads.graph.*;
import com.sora.splineroads.rail.RailSelection;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;

import net.minecraft.server.level.*;
import net.minecraft.world.level.*;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.gametest.*;
import net.minecraftforge.registries.ForgeRegistries;
import org.mtr.core.data.*;
import org.mtr.core.tool.Angle;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.mod.packet.PacketUpdateData;

@GameTestHolder("splineroads") @PrefixGameTestTemplate(false)
public final class RailCrossingFeedbackTests {
    public static RailSelection.Pair track(ServerLevel level,BlockPos center){
        var block=ForgeRegistries.BLOCKS.getValues().stream().filter(RailSelection::node).findFirst().orElseThrow();
        var a=center.offset(-53,0,0);var b=center.offset(53,0,0);
        level.getChunkAt(a);level.getChunkAt(b);level.setBlockAndUpdate(a,block.defaultBlockState());level.setBlockAndUpdate(b,block.defaultBlockState());
        var p=new Position(a.getX(),a.getY(),a.getZ());var q=new Position(b.getX(),b.getY(),b.getZ());
        var styles=new ObjectArrayList<String>();styles.add("default");
        var r=Rail.newRail(p,Angle.E,q,Angle.W,Rail.Shape.TWO_RADII,0,styles,80,80,false,false,true,false,true,TransportMode.TRAIN);
        PacketUpdateData.sendDirectlyToServerRail(new org.mtr.mapping.holder.ServerWorld(level),r);
        return new RailSelection.Pair(a,b);
    }
    @GameTest(templateNamespace="sr_crossing",template="flat_plot",timeoutTicks=700)
    public static void realMtrWideRoadClearsEntireCrossing(GameTestHelper h){
        // The live MTR simulator is installed in the overworld.
        var level=h.getLevel();var at=h.absolutePos(new BlockPos(688,0,3288));
        level.getChunkAt(at);var base=new BlockPos(at.getX(),level.getMinBuildHeight()+4,at.getZ());
        var who=FakePlayerFactory.get(level,new GameProfile(UUID.randomUUID(),"CrossingQA"));who.setGameMode(GameType.CREATIVE);who.moveTo(base.getX(),base.getY(),base.getZ());
        var pair=track(level,base);
        h.runAfterDelay(30,()->{
            level.getChunkAt(pair.from());level.getChunkAt(pair.to());
            h.assertTrue(RailSelection.node(level.getBlockState(pair.from()).getBlock())&&RailSelection.node(level.getBlockState(pair.to()).getBlock()),"施工前 MTR 节点不在地表 "+base+" "+level.getBlockState(pair.from()));
            var live=RailSelection.read(who.getUUID(),level,pair.from(),pair.to());
            var recheck=new java.util.concurrent.atomic.AtomicReference<java.util.concurrent.CompletableFuture<RoadGraph.RailPath>>();
            h.succeedWhen(()->{
                h.assertTrue(live.isDone(),"MTR 未返回轨道");
                if(recheck.get()==null){
                    WideRailCrossingWorldTests.buildAndVerify(who,live.join());
                    level.getChunkAt(pair.from());level.getChunkAt(pair.to());
                    h.assertTrue(RailSelection.node(level.getBlockState(pair.from()).getBlock())&&RailSelection.node(level.getBlockState(pair.to()).getBlock()),"施工覆盖了实体铁路节点 "+level.getBlockState(pair.from()));
                    recheck.set(RailSelection.read(who.getUUID(),level,pair.from(),pair.to()));
                }
                h.assertTrue(recheck.get().isDone(),"等候真实轨段回读");
                h.assertTrue(recheck.get().join().equals(live.join()),"道口施工修改了 MTR 的轨道或节点");
            });
        });
    }
    private RailCrossingFeedbackTests(){}
}