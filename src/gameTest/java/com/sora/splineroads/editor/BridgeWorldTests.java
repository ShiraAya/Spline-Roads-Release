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
public final class BridgeWorldTests {
    @GameTest(template="slope_plot",timeoutTicks=400)
    public static void nativeMedianCarriesTheWholeBridgeFoot(GameTestHelper h){
        var level=h.getLevel();var store=GraphStorage.in(level);var owner=UUID.randomUUID();
        var origin=h.absolutePos(new BlockPos(0,0,0)).offset(9024,0,-9024);
        int floor=level.getMinBuildHeight()+8,deck=floor+5,top=deck+12;
        int caseIndex=0;var pos=new BlockPos.MutableBlockPos();
        for(var kind:List.of(CrossSection.Kind.PLANTING,CrossSection.Kind.MEDIAN,CrossSection.Kind.BARRIER)){
            int x=origin.getX()+caseIndex++*128,z=origin.getZ();double width=kind==CrossSection.Kind.BARRIER?8:4;
            var low=JunctionWorldTests.street(owner,x+12.5,deck,z-24.5,x+12.5,deck,z+25.5);
            var bands=List.of(new CrossSection.Band("reverse",CrossSection.Kind.MOTOR,CrossSection.Flow.REVERSE,4,0,"splineroads:road/asphalt"),
                new CrossSection.Band("refuge",kind,CrossSection.Flow.NONE,width,0,"splineroads:road/asphalt"),
                new CrossSection.Band("forward",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4,0,"splineroads:road/asphalt"));
            low=new RoadGraph.Segment(low.start(),low.end(),low.edge().withProfile(new CrossSection("native_seat",1,bands)));
            var base=JunctionWorldTests.street(owner,x+.5,top,z+.5,x+48.5,top,z+.5);var e=base.edge();
            var upper=new RoadGraph.Segment(base.start(),base.end(),new RoadGraph.Edge(e.id(),owner,e.start(),e.end(),e.out(),e.in(),e.profile(),5,RoadGraph.Structure.ELEVATED));
            for(var road:List.of(low,upper))for(long key:SpatialRoads.Geometry.of(road).chunks())level.getChunk(net.minecraft.world.level.ChunkPos.getX(key),net.minecraft.world.level.ChunkPos.getZ(key));
            // This scene deliberately has no terrain footing, including the new portal search area.
            for(int dx=-8;dx<=56;dx+=8)for(int dz=-40;dz<=40;dz+=8)level.getChunk((x+dx)>>4,(z+dz)>>4);
            for(int dx=-4;dx<=53;dx++)for(int dz=-32;dz<=32;dz++)for(int y=level.getMinBuildHeight();y<=top+8;y++)
                level.setBlock(pos.set(x+dx,y,z+dz),Blocks.AIR.defaultBlockState(),2);
            store.graph.insert(store.graph.revision(),low);store.spatial.install(low);
            var planned=BridgeFoundations.plan(level,store,new EditHistory.Change(UUID.randomUUID(),List.of(),List.of(upper)));
            var placed=planned.after().get(0);var piers=placed.edge().supports().piers();
            h.assertTrue(!piers.isEmpty(),"宽"+kind+"未能承载桥墩");
            h.assertTrue(piers.stream().allMatch(p->Math.abs(p.floor()-deck)<1e-7),"桥墩应坐在原生路面，而不是找不存在的地形 "+kind);
            if(kind==CrossSection.Kind.BARRIER)h.assertTrue(piers.stream().allMatch(p->Math.abs(p.soffit().x()-x-12.5)>1),"桥墩穿过了护栏带中央的实体护栏");
            var geometry=List.of(SpatialRoads.Geometry.of(placed));BridgeFoundations.verify(level,geometry,List.of());
            var restored=GraphStorage.read(GraphStorage.in(level).save(new CompoundTag()));
            h.assertTrue(restored.graph.segment(low.edge().id())!=null,"承台路面保存后丢失");
            store.graph.remove(store.graph.revision(),low.edge().id(),owner);store.spatial.remove(low.edge().id());
            try{BridgeFoundations.verify(level,geometry,List.of());throw new AssertionError("删除原生承台路面后仍接受旧桥墩预览");}
            catch(IllegalStateException expected){h.assertTrue(expected.getMessage().contains("桥墩"),"应报告桥墩基础改变");}
        }
        h.succeed();
    }
    public static RoadGraph.Segment plantedBridge(net.minecraft.server.level.ServerPlayer p,double x,double y,double z){
        var level=p.serverLevel();var store=GraphStorage.in(level);
        var base=JunctionWorldTests.street(p.getUUID(),x-25,y,z,x+25,y,z);
        var standard=StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(s->s.id().equals("o4_green")).findFirst().orElseThrow();
        var bands=new ArrayList<>(standard.bands());bands.add(0,StandardSections.band("acoustic",CrossSection.Kind.NOISE_WALL,CrossSection.Flow.NONE,.5));
        var profile=new CrossSection("planted_bridge",1,bands);var e=base.edge();
        var road=new RoadGraph.Segment(base.start(),base.end(),new RoadGraph.Edge(e.id(),p.getUUID(),e.start(),e.end(),e.out(),e.in(),profile,5,RoadGraph.Structure.AUTO));
        for(var key:SpatialRoads.Geometry.of(road).chunks())level.getChunk(net.minecraft.world.level.ChunkPos.getX(key),net.minecraft.world.level.ChunkPos.getZ(key));
        var plan=EditorServer.candidate(p,store,SpatialRoads.Geometry.of(road));EditorServer.finish(p,plan,store,new CompoundTag());return store.graph.segment(e.id());
    }
    @GameTest(template="slope_plot",timeoutTicks=400)
    public static void automaticBridgeUsesLocalGroundAndSurvivesReload(GameTestHelper h){
        var level=h.getLevel();var p=net.minecraftforge.common.util.FakePlayerFactory.get(level,new com.mojang.authlib.GameProfile(UUID.randomUUID(),"AutoBridge"));
        var base=h.absolutePos(new BlockPos(3,31,7)).offset(-6656,0,5504);int x=base.getX(),z=base.getZ(),y=base.getY();
        for(int dx=-12;dx<=74;dx+=8)for(int dz=-12;dz<=12;dz+=8)level.getChunk((x+dx)>>4,(z+dz)>>4);
        for(int i=-7;i<72;i++)for(int k=-7;k<=7;k++){
            for(int dy=-8;dy<=6;dy++)level.setBlock(new BlockPos(x+i,y+dy,z+k),Blocks.AIR.defaultBlockState(),2);
            level.setBlock(new BlockPos(x+i,y-9,z+k),Blocks.STONE.defaultBlockState(),2);
            if(i<17||i>=51)level.setBlock(new BlockPos(x+i,y-1,z+k),Blocks.STONE.defaultBlockState(),2);
        }
        p.moveTo(x+.5,y,z+.5);var store=GraphStorage.in(level);
        var road=JunctionWorldTests.street(p.getUUID(),x+.5,y,z+.5,x+64.5,y,z+.5);
        var plan=EditorServer.candidate(p,store,SpatialRoads.Geometry.of(road));var resolved=plan.change().after().get(0).edge().supports();
        h.assertTrue(!resolved.raised(8,1)&&resolved.raised(29,-1)&&resolved.raised(29,1)&&!resolved.raised(58,-1),"自动高架未区分两端着地段和中间跨谷段 "+resolved.spans());
        h.assertTrue(resolved.piers().stream().anyMatch(v->Math.abs(v.station()-36)<.01&&v.floor()==y-8),"跨谷位置应有真实地基桥墩");
        for(int i=23;i<30;i++)for(int k=-6;k<=6;k++)level.setBlock(new BlockPos(x+i,y-1,z+k),Blocks.STONE.defaultBlockState(),2);
        try{
            EditorServer.finish(p,plan,store,new CompoundTag());throw new AssertionError("桥跨预览后填平地形却仍可提交");
        }catch(IllegalStateException expected){h.assertTrue(expected.getMessage().contains("架空区间"),"应提示重新预览桥跨");}
        for(int i=23;i<30;i++)for(int k=-6;k<=6;k++)level.setBlock(new BlockPos(x+i,y-1,z+k),Blocks.AIR.defaultBlockState(),2);
        plan=EditorServer.candidate(p,store,SpatialRoads.Geometry.of(road));
        EditorServer.finish(p,plan,store,new CompoundTag());var id=road.edge().id();
        var parts=ContinuousCollision.fixtures(level,id);
        h.assertTrue(parts.stream().anyMatch(f->f.surface()==RoadFixtures.Surface.METAL&&Math.abs(f.width()-.12)<.001&&f.a().x()>x+17&&f.a().x()<x+49),"自动高架没有普通桥金属栏杆");
        h.assertTrue(parts.stream().noneMatch(f->f.surface()==RoadFixtures.Surface.METAL&&f.a().x()<x+8),"着地段误加高架护栏");
        h.assertTrue(level.getBlockState(new BlockPos(x+26,y-4,z)).isAir(),"自动跨谷不应填土");
        h.assertTrue(GraphStorage.read(store.save(new CompoundTag())).graph.segment(id).edge().supports().equals(resolved),"重进后高架区间丢失");h.succeed();
    }
    @GameTest(template="slope_plot",timeoutTicks=300)
    public static void autoJoinsNoisyBridgeAndOneSidedCut(GameTestHelper h){
        noisyBridgeAndCut(h,false);
    }
    @GameTest(template="slope_plot",timeoutTicks=300)
    public static void autoJoinsRepeatedShortExposures(GameTestHelper h){
        noisyBridgeAndCut(h,true);
    }
    private static void noisyBridgeAndCut(GameTestHelper h,boolean repeated){
        var level=h.getLevel();var base=h.absolutePos(new BlockPos(0,32,0)).offset(repeated?-8120:-7860,0,6320);
        int x=base.getX(),y=base.getY(),z=base.getZ();var pos=new BlockPos.MutableBlockPos();
        var road=JunctionWorldTests.street(UUID.randomUUID(),x+.5,y,z+.5,x+72.5,y,z+.5);
        for(long key:SpatialRoads.Geometry.of(road).chunks())level.getChunk(net.minecraft.world.level.ChunkPos.getX(key),net.minecraft.world.level.ChunkPos.getZ(key));
        for(int dx=-1;dx<74;dx++)for(int dz=-7;dz<=7;dz++){
            boolean valley=repeated?(dx-8)%5<4:dx!=16&&dx!=17&&dx!=22;
            boolean slope=repeated?(dx-36)%5<4:dx<42||dx>44;
            boolean drop=dz>0&&dx>=8&&dx<29&&valley;
            boolean bank=dz>=3&&(dx>=36&&dx<53&&slope||dx>=61&&dx<63);
            for(int dy=-2;dy<=7;dy++){
                boolean solid=dy<0?!drop:bank&&dy<(dx>=61?2:3);
                level.setBlock(pos.set(x+dx,y+dy,z+dz),solid?Blocks.STONE.defaultBlockState():Blocks.AIR.defaultBlockState(),2);
            }
        }
        var result=EditorServer.planStructures(level,GraphStorage.in(level),
            new EditHistory.Change(UUID.randomUUID(),List.of(),List.of(road))).after().get(0).edge();
        for(double d=10;d<51;d+=.5){
            final double mid=d;var cut=result.excavation().spans().stream().filter(s->mid>=s.from()&&mid<s.to()).findFirst();
            boolean wall=cut.isPresent()&&cut.get().right()>0;
            h.assertTrue(wall!=result.supports().raised(mid,1),"右侧桥栏与挡墙须连续且互不重叠 "+mid+" spans="+result.supports().spans()+" wall="+wall);
            h.assertTrue(!result.supports().raised(mid,-1)&&cut.map(s->s.left()==0&&!s.roof()).orElse(true),"左侧着地面被错误升级 "+mid);
            if(mid>=38&&mid<50)h.assertTrue(wall,"单侧边坡的短凹口不应切断挡墙 "+mid);
        }
        h.assertTrue(!result.supports().raised(60,1)&&result.excavation().spans().stream().noneMatch(s->s.from()>58&&s.right()>0),"终端的短土齿不应形成孤立挡墙");
        h.succeed();
    }
    @GameTest(template="slope_plot",timeoutTicks=300)
    public static void missingBearingSkipsOnlyItsOwnPier(GameTestHelper h){
        var level=h.getLevel();var origin=h.absolutePos(new BlockPos(0,0,0)).offset(4096,0,4096);
        int ox=origin.getX(),oz=origin.getZ(),floor=level.getMinBuildHeight()+4,y=floor+20;
        for(int x=ox-8;x<=ox+80;x+=8)for(int z=oz-40;z<=oz+40;z+=8)level.getChunk(x>>4,z>>4);
        var pos=new BlockPos.MutableBlockPos();
        // Remove every possible standard or portal footing in the middle span.
        for(int x=0;x<=72;x++)for(int z=-32;z<=32;z++){
            for(int dy=level.getMinBuildHeight();dy<=y+7;dy++)
                level.setBlock(pos.set(ox+x,dy,oz+z),Blocks.AIR.defaultBlockState(),2);
            if((x<24||x>48)&&Math.abs(z)<=5)level.setBlock(pos.set(ox+x,floor-1,oz+z),Blocks.STONE.defaultBlockState(),2);
        }
        var p=net.minecraftforge.common.util.FakePlayerFactory.get(level,new com.mojang.authlib.GameProfile(UUID.randomUUID(),"BridgePlanner"));
        p.moveTo(ox+.5,y,oz+.5);
        var store=GraphStorage.in(level);
        var lower=JunctionWorldTests.street(p.getUUID(),ox+12.5,floor+1,oz-5.5,ox+12.5,floor+1,oz+5.5);
        store.graph.insert(store.graph.revision(),lower);store.spatial.install(lower);
        var base=JunctionWorldTests.street(p.getUUID(),ox+.5,y,oz+.5,ox+72.5,y,oz+.5);
        var e=base.edge();var road=new RoadGraph.Segment(base.start(),base.end(),new RoadGraph.Edge(e.id(),e.owner(),e.start(),e.end(),e.out(),e.in(),e.profile(),5,RoadGraph.Structure.ELEVATED));
        var preview=EditorServer.candidate(p,store,SpatialRoads.Geometry.of(road));
        var authored=preview.change().after().get(0);var piers=authored.edge().supports().piers();
        h.assertTrue(piers.size()==2&&piers.get(0).station()!=12&&piers.get(1).station()==60,"应避开下层车道，跳过虚空墩位，保留后一墩");
        h.assertTrue(piers.stream().allMatch(s->s.floor()==floor),"墩脚未落在完整方块上");
        var first=piers.get(0);var under=BlockPos.containing(first.soffit().x(),floor-1,first.soffit().z());
        level.setBlock(under,Blocks.AIR.defaultBlockState(),2);
        try{EditorServer.finish(p,preview,store,new CompoundTag());throw new AssertionError("missing bearing accepted after preview");}
        catch(IllegalStateException expected){h.assertTrue(expected.getMessage().contains("桥墩"),"unexpected failure "+expected.getMessage());}
        h.assertTrue(store.graph.segment(e.id())==null,"过期预览写入了路网");level.setBlock(under,Blocks.STONE.defaultBlockState(),2);
        preview=EditorServer.candidate(p,store,SpatialRoads.Geometry.of(road));
        EditorServer.finish(p,preview,store,new CompoundTag());
        var live=store.graph.segment(e.id());var loaded=GraphStorage.read(store.save(new CompoundTag())).graph.segment(e.id());
        h.assertTrue(live.equals(loaded)&&loaded.edge().supports().equals(authored.edge().supports()),"存档重读丢失桥墩");
        var split=RoadJunctions.workSections(live,32);
        h.assertTrue(split.stream().flatMap(s->s.edge().supports().piers().stream()).map(BridgePiers.Pier::soffit).toList()
            .equals(piers.stream().map(BridgePiers.Pier::soffit).toList()),"分段改变了桥墩位置");
        h.assertTrue(ContinuousCollision.fixtures(level,e.id()).stream().filter(RoadFixtures.Part::solid).count()>=8,"承载模型没有进入实体碰撞");
        var undo=store.history.pending(p.getUUID(),true);
        EditorServer.applyChange(p,store,store.graph.revision(),undo,EditorServer.validateChange(p,store,undo));EditorServer.checkpoint(p,undo);
        h.assertTrue(store.graph.segment(e.id())==null&&store.graph.segment(lower.edge().id())!=null,"撤销影响了下层道路");h.succeed();
    }
}
