package com.sora.splineroads.editor;

import com.mojang.authlib.GameProfile;
import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.*;
import net.minecraft.server.level.*;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.*;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.gametest.*;

/** Actual selection packets and one normal preview/commit/history transaction. */
@GameTestHolder("sr_free_ramp") @PrefixGameTestTemplate(false)
public final class TrafficDirectionWorldTests {
    private static final TicketType<UUID> TICKET=TicketType.create("sr_traffic_direction_fixture",UUID::compareTo);
    @GameTest(template="flat_plot",batch="traffic_direction_world",timeoutTicks=1200)
    public static void reverseTrafficPreviewCommitAndHistoryPreserveGeometry(GameTestHelper helper)throws Exception{
        new Scenario(helper,false).begin();
    }
    @GameTest(template="flat_plot",batch="traffic_direction_rejection",timeoutTicks=1200)
    public static void reverseTrafficRejectsTwoWaySelectionWithoutMutation(GameTestHelper helper)throws Exception{
        new Scenario(helper,true).begin();
    }
    private static final class Scenario {
        final GameTestHelper helper;final ServerLevel level;final GraphStorage store;final ServerPlayer player;
        final FreeRampWorldTests.Client client=new FreeRampWorldTests.Client();
        final ServerGamePacketListenerImpl prior;final Map<UUID,ServerPlayer> registered;final ServerPlayer priorRegistered;
        final Set<Long> chunks=new HashSet<>();final boolean twoWay;final Point3 base;
        RoadGraph.Segment original,reversed;CompoundTag preview;ConstructionJobs.Job job;
        long preparedRevision;int stage,ticks;boolean finished;
        @SuppressWarnings("unchecked")
        Scenario(GameTestHelper helper,boolean twoWay)throws ReflectiveOperationException{
            this.helper=helper;this.twoWay=twoWay;level=helper.getLevel();store=GraphStorage.in(level);
            var origin=helper.absolutePos(BlockPos.ZERO).offset(twoWay?26800:26000,0,25300);
            base=new Point3(origin.getX(),level.getMinBuildHeight()+4.25,origin.getZ());
            player=FakePlayerFactory.get(level,new GameProfile(UUID.randomUUID(),twoWay?"SRTrafficReject":"SRTrafficReverse"));
            player.setGameMode(GameType.CREATIVE);player.moveTo(base.x()+30,base.y()+10,base.z()+12);
            var field=net.minecraft.server.players.PlayerList.class.getDeclaredField("playersByUUID");field.setAccessible(true);
            registered=(Map<UUID,ServerPlayer>)field.get(level.getServer().getPlayerList());priorRegistered=registered.put(player.getUUID(),player);
            prior=player.connection;player.connection=new ServerGamePacketListenerImpl(level.getServer(),client,player);
        }
        void begin(){helper.onEachTick(this::tick);}
        void tick(){
            if(finished)return;
            try{
                if(++ticks>1100)throw new AssertionError("traffic direction transaction timed out at stage "+stage);
                switch(stage){
                    case 0 -> setupAndPrepare();
                    case 1 -> finishPreviewAndCommit();
                    case 2 -> verifyCommitAndUndo();
                    case 3 -> {
                        helper.assertTrue(store.graph.segment(original.edge().id()).equals(original),"one undo did not restore the original direction and section");
                        client.ask(player,EditorNetwork.message("redo"));stage=4;
                    }
                    case 4 -> {
                        helper.assertTrue(store.graph.segment(reversed.edge().id()).equals(reversed),"one redo did not restore the reversed road exactly");
                        release();helper.succeed();
                    }
                }
            }catch(Throwable failure){
                try{release();}catch(Throwable cleanup){failure.addSuppressed(cleanup);}
                failure.printStackTrace();helper.fail(failure.toString());
            }
        }
        void setupAndPrepare(){
            CrossSection profile;
            if(twoWay)profile=CrossSection.TWO_LANE;
            else{
                var bands=new ArrayList<CrossSection.Band>();
                bands.add(StandardSections.band("left_walk",CrossSection.Kind.WALK,CrossSection.Flow.NONE,2));
                bands.add(StandardSections.band("left_edge",CrossSection.Kind.SHOULDER,CrossSection.Flow.NONE,.5));
                bands.add(StandardSections.band("lane_0",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4));
                bands.add(StandardSections.band("lane_1",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4));
                bands.add(StandardSections.band("right_edge",CrossSection.Kind.SHOULDER,CrossSection.Flow.NONE,.5));
                bands.add(StandardSections.band("right_planting",CrossSection.Kind.PLANTING,CrossSection.Flow.NONE,2));
                profile=new CrossSection("traffic_direction_fixture",1,bands,false,Map.of(),CrossSection.RoadClass.ORDINARY)
                        .withLighting(StreetLights.Config.OFF).withRoadName("方向测试|Direction Test").withSpeedLimit(40);
            }
            var start=new RoadGraph.Node(UUID.randomUUID(),base);var end=new RoadGraph.Node(UUID.randomUUID(),base.add(new Point3(52,0,12)));
            var curve=new RoadCurve(start.position(),base.add(new Point3(18,0,0)),base.add(new Point3(38,0,12)),end.position());
            var road=new RoadGraph.Segment(start,end,new RoadGraph.Edge(UUID.randomUUID(),player.getUUID(),start.id(),end.id(),curve.out(),curve.in(),profile,5,RoadGraph.Structure.GROUND));
            hold(road);var change=new EditHistory.Change(UUID.randomUUID(),List.of(),List.of(road));
            var geometry=EditorServer.validateChange(player,store,change);change=TerrainEdits.prepare(player,store,change,geometry);
            EditorServer.applyChange(player,store,store.graph.revision(),change,geometry);EditorServer.checkpoint(player,change);
            original=store.graph.segment(road.edge().id());preparedRevision=store.graph.revision();
            var request=EditorNetwork.message("batchPrepare");request.putString("Op","reverseTraffic");
            var selected=new ListTag();var row=new CompoundTag();row.putUUID("Id",original.edge().id());row.putLong("Version",store.graph.versionOf(original.edge().id()));selected.add(row);request.put("Selected",selected);
            if(twoWay){
                client.reply=null;client.fragments.reset();request.putLong("Request",++client.request);EditorServer.handle(player,request);
                helper.assertTrue(client.reply!=null&&client.reply.getBoolean("Error"),"two-way traffic reversal was not rejected by the real request handler");
                helper.assertTrue(client.reply.getString("Text").contains("单向"),"two-way traffic reversal failed for an unrelated reason");
                helper.assertTrue(store.graph.revision()==preparedRevision&&store.graph.segment(original.edge().id()).equals(original),"rejected two-way reversal modified live graph");
                release();helper.succeed();return;
            }
            preview=client.ask(player,request);
            if(preview.hasUUID("JobId"))job=store.jobs.command(player,store,command(preview.getUUID("JobId"),"list"),new CompoundTag());
            helper.assertTrue(store.graph.revision()==preparedRevision&&store.graph.segment(original.edge().id()).equals(original),"preparing reverseTraffic changed the live road");
            stage=1;
        }
        void finishPreviewAndCommit(){
            if(job!=null&&job.phase!=ConstructionJobs.Phase.REVIEW){advance();return;}
            if(job!=null)preview=client.ask(player,command(job.id,"list"));
            helper.assertTrue(store.graph.revision()==preparedRevision&&store.graph.segment(original.edge().id()).equals(original),"completed direction preview changed live graph");
            helper.assertTrue(preview.hasUUID("BatchToken")||job!=null,"direction preview returned neither an editable batch nor job");
            var shown=preview.getList("PreviewSegments",Tag.TAG_COMPOUND).stream().map(tag->GraphStorage.readSegment((CompoundTag)tag))
                    .filter(road->road.edge().id().equals(original.edge().id())).findFirst().orElseThrow(()->new AssertionError("direction preview omitted the selected road"));
            helper.assertTrue(TrafficDirections.oneWay(shown)==CrossSection.Flow.REVERSE&&shown.curve().equals(original.curve()),"direction preview did not show a reversed road at the original alignment");
            if(preview.hasUUID("BatchToken")){
                var request=EditorNetwork.message("batchCommit");request.putUUID("Token",preview.getUUID("BatchToken"));client.ask(player,request);
            }else client.ask(player,command(job.id,"build"));
            stage=2;
        }
        void verifyCommitAndUndo(){
            if(job!=null&&job.phase!=ConstructionJobs.Phase.DONE){advance();return;}
            reversed=store.graph.segment(original.edge().id());
            helper.assertTrue(store.graph.revision()==preparedRevision+1,"one confirm did not commit exactly one graph revision");
            helper.assertTrue(TrafficDirections.oneWay(reversed)==CrossSection.Flow.REVERSE,"committed motor traffic did not reverse");
            helper.assertTrue(reversed.start().equals(original.start())&&reversed.end().equals(original.end())&&reversed.curve().equals(original.curve()),"direction change moved the actual curve or endpoints");
            var beforeBands=original.edge().profile().bands();var afterBands=reversed.edge().profile().bands();
            helper.assertTrue(beforeBands.size()==afterBands.size(),"direction change removed physical section bands");
            double left=-original.edge().profile().width()/2;
            for(int i=0;i<beforeBands.size();i++){
                var before=beforeBands.get(i);var after=afterBands.get(i);double center=left+before.width()/2;left+=before.width();
                helper.assertTrue(before.id().equals(after.id())&&before.kind()==after.kind()&&before.width()==after.width()&&before.height()==after.height()&&before.material().equals(after.material()),"physical cross-section changed during reversal");
                for(double factor:new double[]{0,.25,.5,.75,1}){
                    var a=original.ribbon().station(original.ribbon().length()*factor);var b=reversed.ribbon().station(reversed.ribbon().length()*factor);
                    helper.assertTrue(a.at(center).distance(b.at(center))<1e-8,"a physical section band shifted in the committed world");
                }
            }
            helper.assertTrue(GraphStorage.readSegment(GraphStorage.writeSegment(reversed)).equals(reversed),"reversed road lost state in real NBT serialization");
            var oldPaint=RoadPaint.directionArrows(original,original.ribbon(),List.of());var newPaint=RoadPaint.directionArrows(reversed,reversed.ribbon(),List.of());
            helper.assertTrue(!oldPaint.isEmpty()&&!newPaint.isEmpty()&&!oldPaint.equals(newPaint),"direction arrows did not reverse with world traffic");
            client.ask(player,EditorNetwork.message("undo"));stage=3;
        }
        void advance(){
            if(job.paused||!job.active())throw new AssertionError("traffic direction job stopped: "+job.phase+" "+job.message);
            if(job.needed!=null)for(long key:job.needed)holdChunk(key);
            ConstructionJobs.advance(level,store,player,job);TerrainJournal.finishQueued(level);
        }
        void hold(RoadGraph.Segment road){
            for(long key:SpatialRoads.Geometry.of(road).chunks())for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++)
                holdChunk(ChunkPos.asLong(ChunkPos.getX(key)+dx,ChunkPos.getZ(key)+dz));
        }
        void holdChunk(long key){
            var pos=new ChunkPos(key);if(chunks.add(key))level.getChunkSource().addRegionTicket(TICKET,pos,0,player.getUUID());
            level.getChunk(pos.x,pos.z);
        }
        void release(){
            if(finished)return;finished=true;
            try{client.discardUncommitted(player,store);}finally{
                for(long key:chunks)level.getChunkSource().removeRegionTicket(TICKET,new ChunkPos(key),0,player.getUUID());
                player.connection=prior;if(priorRegistered==null)registered.remove(player.getUUID());else registered.put(player.getUUID(),priorRegistered);
            }
        }
    }
    private static CompoundTag command(UUID id,String operation){
        var tag=EditorNetwork.message("draftJob");tag.putUUID("JobId",id);tag.putString("Op",operation);return tag;
    }
    private TrafficDirectionWorldTests(){}
}
