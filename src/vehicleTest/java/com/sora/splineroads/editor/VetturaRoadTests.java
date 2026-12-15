package com.sora.splineroads.editor;

import com.antaurora.vettura.vehicle.physics.LevelVehicleWorld;
import com.antaurora.vettura.vehicle.physics.VehicleWorld;
import com.sora.splineroads.graph.CrossSection;
import com.sora.splineroads.graph.LaneTapers;
import com.sora.splineroads.graph.Point3;
import com.sora.splineroads.graph.RoadGraph;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraftforge.gametest.*;

@GameTestHolder("sr_vehicle")
@PrefixGameTestTemplate(false)
public final class VetturaRoadTests {
    @GameTest(template="flat_plot")
    public static void wheelsFindElevatedDeckAndSlope(GameTestHelper h){
        try { verifyNativeDeck(h); } catch (Throwable error) {error.printStackTrace();throw error;}
    }
    @GameTest(template="flat_plot")
    public static void firstWheelAtOldRoadAfterTeleport(GameTestHelper h){
        var level=h.getLevel();var original=GraphStorage.in(level).spatial;var oldCity=new SpatialRoads();
        var origin=h.absolutePos(BlockPos.ZERO);int x=(origin.getX()+27600)&~15,z=((origin.getZ()+19200)&~15)+8;
        double y=level.getMaxBuildHeight()-40.75;var id=UUID.randomUUID();
        for(int from:new int[]{x,x+2048}){
            var road=JunctionWorldTests.street(id,from+1,y,z,from+46,y,z);
            var g=SpatialRoads.Geometry.of(road);oldCity.add(g);
            for(long k:g.chunks())level.getChunk(net.minecraft.world.level.ChunkPos.getX(k),net.minecraft.world.level.ChunkPos.getZ(k));
        }
        net.minecraft.world.entity.Entity truck=com.antaurora.vettura.vehicle.PickupTruckEntity.create(com.antaurora.vettura.registry.VetturaEntities.PICKUP_T15.get(),
                level,new net.minecraft.world.phys.Vec3(x+7,y+.6,z),0);
        try{
            ContinuousCollision.bind(level,oldCity);
            ContinuousCollision.prepareVehicles(level);
            var tiles=oldCity.vehicles;
            h.assertTrue(tiles.builds+tiles.diskHits==0,"没有车辆的旧道路不应在绑定或下一刻生成瓦片");
            level.addFreshEntity(truck);var world=new LevelVehicleWorld(level,null);var wheel=new VehicleWorld.Ground();
            for(double px:new double[]{x+7.3,x+16.3,x+2055.3}){
                var pos=BlockPos.containing(px,y-.01,z+.3);
                h.assertTrue(level.getBlockState(pos).isAir(),"测试旧路意外出现原生路板");
                if(px>x+100)h.assertTrue(tiles.at(pos).isEmpty(),"附近车辆预热了两公里外的旧路");
                truck.teleportTo(px,y+.6,z+.3);
                h.assertTrue(world.ground(px,z+.3,y,y+.8,y-.8,wheel)&&wheel.found&&Math.abs(wheel.height-y)<.04,
                        "进入区块后的首次探测没有命中旧路 "+pos);
                h.assertTrue(world.solid(px,y-.05,z+.3,new VehicleWorld.Push()),"进入区块后的车体没有命中旧路 "+pos);
                ContinuousCollision.prepareVehicles(level);
            }
        }finally{truck.discard();ContinuousCollision.bind(level,original);}
        h.succeed();
    }
    @GameTest(templateNamespace="sr_tunnel_vehicle",template="flat_plot",timeoutTicks=600)
    public static void nativeWheelsAndBodyAtTunnelAccess(GameTestHelper h){
        var level=h.getLevel();var owner=UUID.randomUUID();
        var player=net.minecraftforge.common.util.FakePlayerFactory.get(level,new com.mojang.authlib.GameProfile(owner,"TunnelDrive"));
        var origin=h.absolutePos(new BlockPos(0,0,0));
        var site=new Point3(origin.getX()+18000.5,level.getMinBuildHeight()+24,origin.getZ()+13800.5);
        player.moveTo(site.x(),site.y(),site.z());
        var link=FourthRoundTests.ordinaryMedianScene(player,site,RoadGraph.Structure.TUNNEL);
        var store=GraphStorage.in(level);var path=link.ribbon();
        var target=store.spatial.incident(link.end().id()).stream().filter(id->!id.equals(link.edge().id())).map(store.graph::segment).findFirst().orElseThrow().ribbon();
        var world=new LevelVehicleWorld(level,null);var wheel=new VehicleWorld.Ground();var push=new VehicleWorld.Push();
        for(var lane:LaneTapers.lanes(link.edge().profile())){
            boolean reverse=lane.flow()==CrossSection.Flow.REVERSE;
            int steps=(int)Math.ceil(path.length()+6);
            for(int i=0;i<=steps;i++){
                double at=(path.length()+6)*(reverse?steps-i:i)/steps;
                for(double axle:new double[]{-1.35,1.35}){
                    double distance=at+axle;
                    var st=distance<=path.length()?path.station(distance):target.station(distance-path.length());
                    for(double lateral:new double[]{-.8,.8}){
                        var p=st.at(lane.center()+lateral);
                        h.assertTrue(world.ground(p.x(),p.z(),p.y(),p.y()+.8,p.y()-.8,wheel)&&wheel.found&&Math.abs(wheel.height-p.y())<.15,
                            "Vettura 车轮未命中地道连续行车面，里程 "+distance+" 车道 "+lane.id());
                        h.assertTrue(!world.solid(p.x(),p.y()+1.1,p.z(),push),"Vettura 车身碰到地道障碍，里程 "+distance+" 车道 "+lane.id());
                    }
                }
            }
        }
        h.succeed();
    }
    @GameTest(template="flat_plot")
    public static void twoBuildersKeepIndependentShortRoads(GameTestHelper h){
        var level=h.getLevel();var store=GraphStorage.in(level);
        var origin=h.absolutePos(new BlockPos(4,12,4));var jobs=new java.util.ArrayList<ConstructionJobs.Job>();
        var players=new java.util.ArrayList<net.minecraft.server.level.ServerPlayer>();
        for(int i=0;i<2;i++){
            var p=net.minecraftforge.common.util.FakePlayerFactory.get(level,new com.mojang.authlib.GameProfile(UUID.randomUUID(),"RoadBuilder"+i));players.add(p);p.setGameMode(net.minecraft.world.level.GameType.CREATIVE);
            int x=origin.getX(),z=origin.getZ()+i*22;double y=level.getMaxBuildHeight()-92;
            p.moveTo(x,y,z);var road=JunctionWorldTests.street(p.getUUID(),x,y,z,x+32,y,z);
            var job=new ConstructionJobs.Job(UUID.randomUUID(),p.getUUID(),java.util.List.of(road),store.graph.revision());job.buildWhenClear=true;jobs.add(job);
        }
        for(int tick=0;tick<120&&jobs.stream().anyMatch(j->j.phase!=ConstructionJobs.Phase.DONE);tick++){
            for(int i=0;i<2;i++){
                var job=jobs.get(i);
                if(job.phase==ConstructionJobs.Phase.REVIEW){
                    h.assertTrue(job.deltas().stream().anyMatch(TerrainEdits::needsReview),"只有涉及实体地形才能要求确认");
                    job.phase=ConstructionJobs.Phase.BUILD;
                }
                if(!job.active())continue;
                if(job.needed!=null)for(long key:job.needed)level.getChunk(net.minecraft.world.level.ChunkPos.getX(key),net.minecraft.world.level.ChunkPos.getZ(key));
                ConstructionJobs.advance(level,store,players.get(i),job);
                h.assertTrue(!job.paused,job.message);
            }
        }
        for(int i=0;i<2;i++){
            var j=jobs.get(i);h.assertTrue(j.phase==ConstructionJobs.Phase.DONE,"两位建造者的短路段应在后台完成 "+j.phase);
            var roads=j.steps.get(0).after();h.assertTrue(roads.stream().allMatch(r->r.edge().owner().equals(j.owner)),"道路所有者不一致");
            var del=new EditHistory.Change(UUID.randomUUID(),roads,java.util.List.of());
            EditorServer.applyChange(players.get(i),store,store.graph.revision(),del,java.util.List.of());EditorServer.checkpoint(players.get(i),del);
        }
        h.succeed();
    }
    private static void verifyNativeDeck(GameTestHelper h){
        var level=h.getLevel();
        var store=GraphStorage.in(level);
        var at=h.absolutePos(new BlockPos(5,36,5));int x=at.getX(),z=at.getZ();double y=level.getMaxBuildHeight()-42.75;
        var owner=UUID.randomUUID();
        var player=net.minecraftforge.common.util.FakePlayerFactory.get(level,new com.mojang.authlib.GameProfile(owner,"NativeDeck"));
        player.setGameMode(net.minecraft.world.level.GameType.CREATIVE);player.moveTo(x,y,z);
        var road=JunctionWorldTests.street(owner,x,y,z,x+32,y,z);
        var slope=JunctionWorldTests.street(owner,x+32,y,z,x+64,y+4,z);
        var world=new LevelVehicleWorld(level,null);var wheel=new VehicleWorld.Ground();
        try{
            var pieces=java.util.List.of(road,slope);
            var geometry=pieces.stream().map(SpatialRoads.Geometry::of).toList();
            for(var g:geometry)for(long k:g.chunks())level.getChunk(net.minecraft.world.level.ChunkPos.getX(k),net.minecraft.world.level.ChunkPos.getZ(k));
            var build=new EditHistory.Change(UUID.randomUUID(),java.util.List.of(),pieces);
            EditorServer.applyChange(player,store,store.graph.revision(),build,geometry);EditorServer.checkpoint(player,build);
            for(int i=2;i<63;i+=3){
                double expected=y+Math.max(0,i-32)/8.;
                level.getChunk((x+i)>>4,z>>4);
                h.assertTrue(com.sora.splineroads.RoadCollisionBlocks.isDeck(level.getChunk((x+i)>>4,z>>4).getBlockState(BlockPos.containing(x+i,expected-.01,z))),"区块应直接包含原生路面方块");
                h.assertTrue(world.ground(x+i+.1,z+.4,expected,expected+1,expected-1,wheel)&&wheel.found&&Math.abs(wheel.height-expected)<.12,"车轮未识别桥面或坡面 "+i+" Y="+wheel.height);
            }
            // A pre-existing virtual road can be upgraded through the player's property command.
            var originalWheel=new VehicleWorld.Ground();var originalBody=new VehicleWorld.Push();
            h.assertTrue(world.ground(x+12.4,z+.4,y,y+1,y-1,originalWheel)&&originalWheel.found&&
                    world.solid(x+12.4,y-.05,z+.4,originalBody),"原生路面接触数据缺失");
            var missing=BlockPos.containing(x+12,y-.01,z);level.setBlockAndUpdate(missing,net.minecraft.world.level.block.Blocks.AIR.defaultBlockState());
            h.assertTrue(world.ground(x+12.4,z+.4,y,y+.8,y-.8,wheel)&&wheel.found&&Math.abs(wheel.height-y)<.04,
                    "旧桥没有原生碰撞块时，Vettura 车轮未读取路网");
            h.assertTrue(level.getBlockState(missing).isAir(),"车轮探测修改了旧世界");
            h.assertTrue(world.solid(x+12.4,y-.05,z+.4,new VehicleWorld.Push()),"旧桥没有原生碰撞块时车身未命中");
            var virtualBody=new VehicleWorld.Push();
            h.assertTrue(world.ground(x+12.4,z+.4,y,y+1,y-1,wheel)&&wheel.found&&
                    wheel.height==originalWheel.height&&wheel.nx==originalWheel.nx&&wheel.ny==originalWheel.ny&&
                    wheel.nz==originalWheel.nz&&wheel.grip==originalWheel.grip&&wheel.source==originalWheel.source,
                    "旧桥替代碰撞改变了轮高、法向或抓地力");
            h.assertTrue(world.solid(x+12.4,y-.05,z+.4,virtualBody)&&virtualBody.depth==originalBody.depth&&
                    virtualBody.nx==originalBody.nx&&virtualBody.ny==originalBody.ny&&virtualBody.nz==originalBody.nz,
                    "旧桥替代碰撞改变了车体接触");
            level.setBlockAndUpdate(missing,net.minecraft.world.level.block.Blocks.STONE.defaultBlockState());
            h.assertTrue(world.solid(x+12.4,y+.4,z+.4,virtualBody),"原生实心方块应优先于旧桥碰撞");
            level.setBlockAndUpdate(missing,net.minecraft.world.level.block.Blocks.AIR.defaultBlockState());
            h.assertTrue(!world.solid(x+12.4,y+.4,z+.4,virtualBody),"拆除原生方块后仍读取旧碰撞");
            var selected=new net.minecraft.nbt.ListTag();var row=new net.minecraft.nbt.CompoundTag();
            row.putUUID("Id",road.edge().id());row.putLong("Version",store.graph.versionOf(road.edge().id()));selected.add(row);
            var input=new net.minecraft.nbt.CompoundTag();input.putString("Op","bakeDeck");input.put("Selected",selected);
            var refresh=EditorServer.changes(player,store,input);var refreshed=refresh.after().stream().map(SpatialRoads.Geometry::of).toList();
            EditorServer.applyChange(player,store,store.graph.revision(),refresh,refreshed);EditorServer.checkpoint(player,refresh);
            h.assertTrue(com.sora.splineroads.RoadCollisionBlocks.isDeck(level.getBlockState(missing)),"已建道路手动生成碰撞方块");
            var slopePos=BlockPos.containing(x+47,y+15/8d-.04,z);
            var slopeEntity=level.getBlockEntity(slopePos);
            h.assertTrue(slopeEntity!=null,"坡面应存储采样形状");
            var saved=slopeEntity.saveWithFullMetadata();var loaded=net.minecraft.world.level.block.entity.BlockEntity.loadStatic(slopePos,level.getBlockState(slopePos),saved);
            h.assertTrue(loaded!=null&&java.util.Arrays.equals(saved.getIntArray("Boxes"),loaded.saveWithFullMetadata().getIntArray("Boxes")),"坡面方块序列化丢失形状");
            var hull=new VehicleWorld.Push();
            h.assertTrue(world.solid(x+12.5,y-.05,z+.3,hull),"车体未识别路面实体");
            world.ground(x+12,z+.4,y-4,y-3,y-6,wheel);h.assertTrue(!wheel.found,"桥下空气被当成路面");
            var tiles=store.spatial.vehicles;long bakedBeforeDrive=tiles.builds;
            var testChunk=new net.minecraft.world.level.ChunkPos(missing).toLong();
            long hits=tiles.diskHits;tiles.forget(testChunk);tiles.changed(testChunk);tiles.flush(level,store.spatial);
            h.assertTrue(tiles.diskHits>hits&&tiles.builds==bakedBeforeDrive,"再次载入区块应复用碰撞瓦片");
            var car=new com.antaurora.vettura.vehicle.physics.VehiclePhysics(com.antaurora.vettura.vehicle.physics.VehicleSpec.fromT15().build());
            car.reset(x+13,y+1,z+.4,new org.joml.Quaterniond().rotationY(Math.PI/2));
            for(int i=0;i<55;i++)car.tick(com.antaurora.vettura.vehicle.physics.VehicleInput.IDLING,world);
            int grounded=0;for(boolean contact:car.contact)if(contact)grounded++;
            h.assertTrue(grounded>=2&&car.com.y>y,"皮卡没有在桥面落稳 "+grounded+" / "+car.com.y);
            double fromX=car.com.x;car.wake();car.v.set(6,0,0);
            for(int i=0;i<24;i++)car.tick(com.antaurora.vettura.vehicle.physics.VehicleInput.IDLING,world);
            h.assertTrue(car.com.x>fromX+1&&car.com.y>y,"皮卡滑行时穿过桥面 "+car.com.x+" / "+car.com.y);
            h.assertTrue(bakedBeforeDrive==store.spatial.vehicles.builds,"行车物理触发了路面碰撞重建");
            var delete=new EditHistory.Change(UUID.randomUUID(),pieces,java.util.List.of());
            EditorServer.applyChange(player,store,store.graph.revision(),delete,java.util.List.of());EditorServer.checkpoint(player,delete);
            world.ground(x+12,z+.4,y,y+1,y-1,wheel);h.assertTrue(!wheel.found,"拆除后仍有车轮支撑");
        }finally{store.spatial.remove(road.edge().id());store.spatial.remove(slope.edge().id());}
        h.succeed();
    }
}
