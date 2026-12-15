package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;

/** Integrated server fixtures. Every probe is removed before the actual client drag. */
public final class ParkingChecks {
    private static void reject(String reason,Runnable test){
        try{test.run();throw new AssertionError("Accepted "+reason);}
        catch(IllegalArgumentException expected){
            if(!expected.getMessage().contains(reason))throw expected;
            System.out.println("PARKING rejected "+expected.getMessage());
        }
    }
    public static void installNeighbor(ServerPlayer player){
        var level=player.serverLevel();
        level.getGameRules().getRule(net.minecraft.world.level.GameRules.RULE_RANDOMTICKING).set(0,player.getServer());
        var segment=NativeDrawingPierFixture.road(player.getUUID(),new Point3(-24,-60,26),new Point3(48,-60,26),
            NativeDrawingPierFixture.section("o2_yellow"),RoadGraph.Structure.GROUND);
        NativeDrawingPierFixture.installRoad(player,segment);
    }
    public static String roadSignature(ServerPlayer p){
        var graph=GraphStorage.in(p.serverLevel()).graph;
        if(graph.edges().size()!=1)throw new AssertionError("expected one neighboring road");
        var edge=graph.edges().iterator().next();
        return GraphStorage.writeSegment(graph.segment(edge.id())).toString();
    }
    public static void noGate(ServerPlayer p){
        var level=p.serverLevel();
        var query=new net.minecraft.world.phys.AABB(-8,-60,-8,15,-52,15);
        if(!StreetDecorStore.server(level).objects().isEmpty()||
           StreetDecorStore.contacts(java.util.List.of(),level,query).iterator().hasNext())throw new AssertionError("stale gate");
    }
    public static void laterEdits(ServerPlayer player){
        var level=player.serverLevel();
        level.setBlock(new BlockPos(1,-61,2),Blocks.GOLD_BLOCK.defaultBlockState(),2);
        level.setBlock(new BlockPos(4,-60,0),Blocks.BRICKS.defaultBlockState(),2);
        var bench=new StreetDecor(UUID.randomUUID(),player.getUUID(),StreetDecor.Kind.BENCH,new Point3(1,-60,6),0);
        StreetDecorStore.server(level).replace(player,null,bench);
        // Exercise the ownership files after eviction, without relying on undo.
        var store=GraphStorage.in(level);
        store.history.retain(java.util.Set.of());store.setDirty();level.getDataStorage().save();
    }
    public static void checkRemoval(ServerPlayer player,boolean removed){
        var level=player.serverLevel();
        if(!level.getBlockState(new BlockPos(1,-61,2)).is(Blocks.GOLD_BLOCK)
            ||!level.getBlockState(new BlockPos(4,-60,0)).is(Blocks.BRICKS)
            ||StreetDecorStore.server(level).objects().stream().noneMatch(o->o.kind==StreetDecor.Kind.BENCH))
            throw new AssertionError("player modifications lost");
        if(GraphStorage.in(level).parking.sites().size()!=(removed?0:2))throw new AssertionError("stale site");
        for(int x=-3;x<25;x++)for(int z=-15;z<17;z++){
            if(x==1&&z==2)continue;
            var at=new BlockPos(x,-61,z);var state=level.getBlockState(at);
            if(removed?!state.is(Blocks.GRASS_BLOCK):!(state.getBlock() instanceof com.sora.splineroads.ParkingFloor))
                throw new AssertionError("wrong floor "+at+" "+state);
            if(removed&&com.sora.splineroads.HandPaving.isStop(level.getBlockState(at.above())))throw new AssertionError("stale stop");
        }
    }
    public static String state(ServerPlayer p){
        var store=GraphStorage.in(p.serverLevel());
        var t=new CompoundTag();t.putString("Op","list");
        var job=store.jobs.command(p,store,t,new CompoundTag());
        return job==null?"no job":job.phase+" "+job.applied+"/"+job.steps.size()+" "+job.message;
    }
    public static void conflicts(ServerPlayer player){
        var level=player.serverLevel();var store=GraphStorage.in(level);
        var lot=ParkingLayout.Bounds.of(0,0,13,12);
        var ground=ParkingArea.inspect(level,lot,-61,true);
        var center=new BlockPos(5,-61,5);
        var before=level.getBlockState(center);
        var msg=new CompoundTag();
        msg.putInt("X0",0);msg.putInt("Z0",0);msg.putInt("X1",13);msg.putInt("Z1",12);
        msg.putString("Op","pave");msg.putString("Material","splineroads:road_block");
        msg.putInt("Y",-61);msg.putInt("Length",5);msg.putInt("Width",3);msg.putInt("Aisle",6);
        msg.putString("Direction","X");msg.putLong("Ground",ground.fingerprint());
        Runnable commit=()->ParkingArea.build(player,store,msg);
        try{
            level.setBlock(center,Blocks.DIRT.defaultBlockState(),2);reject("预览后",commit);
            level.setBlock(center,Blocks.AIR.defaultBlockState(),2);reject("高差",commit);
            level.setBlock(center,Blocks.CHEST.defaultBlockState(),2);reject("非自然地面",commit);
            if(level.getBlockEntity(center)==null)throw new AssertionError("lost container");
        }finally{level.setBlock(center,before,2);}
        var furniture=StreetDecorStore.server(level);
        var bench=new StreetDecor(UUID.randomUUID(),player.getUUID(),StreetDecor.Kind.BENCH,new Point3(5,-60,5),0);
        furniture.replace(player,null,bench);
        try{reject("设施",commit);}finally{furniture.replace(player,bench,null);}
        var a=new RoadGraph.Node(UUID.randomUUID(),new Point3(-12,-59.9,5));
        var b=new RoadGraph.Node(UUID.randomUUID(),new Point3(22,-59.9,5));
        var line=RoadCurve.line(a.position(),b.position());
        var edge=new RoadGraph.Edge(UUID.randomUUID(),player.getUUID(),a.id(),b.id(),line.out(),line.in(),
            CrossSection.TWO_LANE,5,RoadGraph.Structure.GROUND);
        store.spatial.install(new RoadGraph.Segment(a,b,edge));
        try{reject("道路",commit);}finally{store.spatial.remove(edge.id());}
        if(!ground.equals(ParkingArea.inspect(level,lot,-61,true)))throw new AssertionError("probe changed terrain");
    }
}
