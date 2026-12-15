package com.sora.splineroads.editor;

import com.mojang.authlib.GameProfile;
import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.*;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.*;
import net.minecraft.network.protocol.game.ClientboundCustomPayloadPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.*;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.gametest.*;

/** Live dispatch and streamed construction regressions for the editor feedback. */
@GameTestHolder("splineroads") @PrefixGameTestTemplate(false)
public final class LocalEditHistoryWorldTests {
    private static final class Client extends Connection {
        final PreviewTransfer fragments=new PreviewTransfer();CompoundTag reply;long request;
        Client(){super(PacketFlow.SERVERBOUND);}
        @Override public void send(Packet<?> packet){
            if(!(packet instanceof ClientboundCustomPayloadPacket frame)||!frame.getIdentifier().toString().equals("splineroads:editor"))return;
            var bytes=frame.getData();
            try{
                if(bytes.readVarInt()!=1)throw new AssertionError("Unexpected editor reply");
                var tag=bytes.readNbt();
                if(tag!=null&&tag.getString("Action").equals("status")&&tag.getLong("Request")==request)
                    reply=tag.contains("PreviewPart")?fragments.receive(tag):tag;
            }finally{bytes.release();}
        }
        CompoundTag ask(ServerPlayer player,CompoundTag input){
            reply=null;fragments.reset();input.putLong("Request",++request);EditorServer.handle(player,input);
            if(reply==null||reply.getBoolean("Error"))throw new AssertionError("Editor rejected "+input.getString("Action")+": "+(reply==null?"no response":reply.getString("Text")));
            return reply;
        }
    }
    @GameTest(template="flat_plot",timeoutTicks=300)
    public static void interchangeSignMoveUsesImmediateLocalBatch(GameTestHelper h){
        var level=h.getLevel();var store=GraphStorage.in(level);
        var base=h.absolutePos(new BlockPos(4,84,4)).offset(-1800,0,2200);
        var player=FakePlayerFactory.get(level,new GameProfile(UUID.randomUUID(),"SRLocalFixture"));
        player.setGameMode(GameType.CREATIVE);player.moveTo(base.getX(),base.getY(),base.getZ());
        UUID group=UUID.randomUUID();
        var road=JunctionWorldTests.street(player.getUUID(),base.getX(),base.getY(),base.getZ(),base.getX()+32,base.getY(),base.getZ());
        var knots=List.of(new InterchangeLayout.Knot(road.start().position(),road.edge().profile().width()),new InterchangeLayout.Knot(road.end().position(),road.edge().profile().width()));
        var piece=new InterchangeLayout.Piece(group,InterchangeLayout.Style.TURBINE,0,"测试主路",knots,List.of(),0);
        var sign=new Gantries.Gantry(UUID.randomUUID(),road.ribbon().station(16).center(),6,Gantries.Kind.SIGN,false,"城区","City",256);
        road=new RoadGraph.Segment(road.start(),road.end(),road.edge().withInterchange(piece).withGantries(List.of(sign)));
        store.graph.insert(store.graph.revision(),road);store.spatial.install(road);
        for(long key:store.spatial.get(road.edge().id()).chunks())level.getChunk(ChunkPos.getX(key),ChunkPos.getZ(key));
        var geometry=store.spatial.get(road.edge().id());var terrain=new HashMap<>(store.terrain);int jobs=store.jobs.save().size();
        var rows=new ListTag();var row=new CompoundTag();row.putUUID("Id",road.edge().id());row.putLong("Version",store.graph.versionOf(road.edge().id()));rows.add(row);
        var prepare=EditorNetwork.message("batchPrepare");prepare.putString("Op","rampSign");prepare.put("Selected",rows);
        prepare.putUUID("FixtureId",sign.id());prepare.put("Shift",GraphStorage.point(new Point3(2,3,24)));prepare.putInt("Rotation",6);
        var client=new Client();var connection=player.connection;player.connection=new ServerGamePacketListenerImpl(level.getServer(),client,player);
        try{
            var reply=client.ask(player,prepare);
            h.assertTrue(reply.hasUUID("BatchToken")&&!reply.getBoolean("Queued")&&!reply.hasUUID("Inspection"),"移动立交标牌仍进入整路施工规划");
            h.assertTrue(store.jobs.save().size()==jobs&&store.graph.segment(road.edge().id()).equals(road),"预览修改了路网或新建后台任务");
            var commit=EditorNetwork.message("batchCommit");commit.putUUID("Token",reply.getUUID("BatchToken"));client.ask(player,commit);
            var after=store.spatial.get(road.edge().id());
            h.assertTrue(after.ribbon()==geometry.ribbon()&&after.decks()==geometry.decks(),"标牌提交重新生成了未改动的路面");
            h.assertTrue(store.terrain.equals(terrain)&&store.jobs.save().size()==jobs,"标牌提交改变了土建所有权或新建施工任务");
            h.assertTrue(after.segment().edge().gantries().get(0).pose().rotation()==6,"标牌旋转未保存");
            var undo=store.history.pending(player.getUUID(),true);EditorServer.applyRoadHistory(player,store,undo,true);
            h.assertTrue(store.graph.segment(road.edge().id()).edge().gantries().get(0).equals(sign),"标牌局部撤销未恢复原姿态");
        }finally{player.connection=connection;}
        h.succeed();
    }
    @GameTest(template="flat_plot",timeoutTicks=600)
    public static void ordinaryQueuedRoadsUndoTheLastAuthoredWholeRoad(GameTestHelper h){
        var level=h.getLevel();var data=new CompoundTag();data.putInt("Schema",1);var store=GraphStorage.read(data);
        var base=h.absolutePos(new BlockPos(4,4,4)).offset(-2400,0,-2000);
        double y=level.getMinBuildHeight()+4;
        var player=FakePlayerFactory.get(level,new GameProfile(UUID.randomUUID(),"SRQueueHistory"));
        player.setGameMode(GameType.CREATIVE);player.moveTo(base.getX(),y,base.getZ());
        var far=JunctionWorldTests.street(player.getUUID(),base.getX(),y,base.getZ()+48,base.getX()+150,y,base.getZ()+48);
        var near=JunctionWorldTests.street(player.getUUID(),base.getX(),y,base.getZ(),base.getX()+150,y,base.getZ());
        var request=new CompoundTag();request.putBoolean("ManualQueue",true);
        var first=store.jobs.enqueueDraft(player,store,List.of(far),request,new CompoundTag());
        var second=store.jobs.enqueueDraft(player,store,List.of(near),request,new CompoundTag());
        h.assertTrue(first.editRequest==null&&second.editRequest==null&&second.sections.size()>1,"测试未覆盖普通绘制的分段队列");
        int[] stage={0};Set<UUID> nearIds=new HashSet<>(),farIds=new HashSet<>(),unfinishedIds=new HashSet<>();
        ConstructionJobs.Job[] third={null};
        h.onEachTick(()->{
            // Finish the newer nearby road first to exercise out-of-order chunk completion.
            var job=stage[0]>=4?third[0]:stage[0]==1?first:second;
            for(int i=0;i<4&&job.active();i++){
                if(job.needed!=null)for(long key:job.needed)level.getChunk(ChunkPos.getX(key),ChunkPos.getZ(key));
                ConstructionJobs.advance(level,store,player,job);TerrainJournal.finishQueued(level);
                h.assertTrue(!job.paused,"普通道路施工或历史重放失败："+job.message);
                if(stage[0]==4&&job.applied>0)break;
            }
            if(stage[0]==0&&second.phase==ConstructionJobs.Phase.DONE){
                second.previewChange().after().forEach(s->nearIds.add(s.edge().id()));stage[0]=1;
            }else if(stage[0]==1&&first.phase==ConstructionJobs.Phase.DONE){
                first.previewChange().after().forEach(s->farIds.add(s.edge().id()));
                var change=store.history.pending(player.getUUID(),true);
                h.assertTrue(change.id().equals(second.id),"撤销按后台完工顺序跳过后造的道路");
                store.jobs.replay(player,store,change.id(),true,new CompoundTag());stage[0]=2;
            }else if(stage[0]==2&&second.phase==ConstructionJobs.Phase.CANCELLED){
                h.assertTrue(nearIds.stream().noneMatch(id->store.graph.segment(id)!=null)&&farIds.stream().allMatch(id->store.graph.segment(id)!=null),"撤销没有整条移除后造道路，或误删先造道路");
                h.assertTrue(store.history.pending(player.getUUID(),true).id().equals(first.id),"先造道路没有保留为下一条撤销记录");
                var redo=store.history.pending(player.getUUID(),false);store.jobs.replay(player,store,redo.id(),false,new CompoundTag());stage[0]=3;
            }else if(stage[0]==3&&second.phase==ConstructionJobs.Phase.DONE){
                h.assertTrue(nearIds.stream().allMatch(id->store.graph.segment(id)!=null),"重做遗漏普通道路的施工分段");
                var newest=JunctionWorldTests.street(player.getUUID(),base.getX(),y,base.getZ()+96,base.getX()+150,y,base.getZ()+96);
                third[0]=store.jobs.enqueueDraft(player,store,List.of(newest),request,new CompoundTag());stage[0]=4;
            }else if(stage[0]==4&&job.applied>0){
                h.assertTrue(job.phase==ConstructionJobs.Phase.BUILD&&job.applied<job.steps.size(),"测试未覆盖部分道路已经显示的未完工任务");
                job.previewChange().after().forEach(s->unfinishedIds.add(s.edge().id()));
                h.assertTrue(store.jobs.undoUnfinished(player,store,new CompoundTag()),"撤销跳过部分建成的新路");stage[0]=5;
            }else if(stage[0]==5&&job.phase==ConstructionJobs.Phase.CANCELLED){
                h.assertTrue(unfinishedIds.stream().noneMatch(id->store.graph.segment(id)!=null)&&nearIds.stream().allMatch(id->store.graph.segment(id)!=null),"撤销未完工道路误删了先前完成的道路");
                h.assertTrue(store.history.pending(player.getUUID(),true).id().equals(second.id),"取消未完工道路消耗了旧路的撤销记录");
                h.succeed();
            }
        });
    }
    private LocalEditHistoryWorldTests(){}
}
