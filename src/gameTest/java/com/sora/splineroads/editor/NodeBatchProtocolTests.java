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
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.gametest.*;

@GameTestHolder("splineroads") @PrefixGameTestTemplate(false)
public final class NodeBatchProtocolTests {
    private static void check(boolean value,String message){if(!value)throw new AssertionError(message);}
    /** Exercise actual server dispatch and the encoded Forge reply, including preview fragments. */
    private static final class Client extends Connection {
        final PreviewTransfer fragments=new PreviewTransfer();CompoundTag reply;long request;
        Client(){super(PacketFlow.SERVERBOUND);}
        @Override public void send(Packet<?> packet){
            if(!(packet instanceof ClientboundCustomPayloadPacket frame)||!frame.getIdentifier().toString().equals("splineroads:editor"))return;
            var bytes=frame.getData();
            try{
                check(bytes.readVarInt()==1,"Unexpected editor reply discriminator");var tag=bytes.readNbt();
                if(tag!=null&&tag.getLong("Request")==request)reply=tag.contains("PreviewPart")?fragments.receive(tag):tag;
            }finally{bytes.release();}
        }
        CompoundTag ask(ServerPlayer player,CompoundTag input){
            request++;return poll(player,input);
        }
        CompoundTag poll(ServerPlayer player,CompoundTag input){
            reply=null;fragments.reset();input.putLong("Request",request);EditorServer.handle(player,input);
            check(reply!=null&&!reply.getBoolean("Error"),"Node protocol rejected: "+(reply==null?"no reply":reply.getString("Text")));return reply;
        }
    }
    private static CompoundTag prepare(NodeEditDraft draft,UUID nonce){
        var input=EditorNetwork.message("batchPrepare");input.putString("Op","nodeBatch");input.putUUID("DraftId",nonce);input.put("NodeEdits",NodeEditDraft.write(draft.edits()));return input;
    }
    private static CompoundTag job(UUID id,String op){
        var input=EditorNetwork.message("draftJob");input.putUUID("JobId",id);input.putString("Op",op);input.putBoolean("NodePreview",true);return input;
    }
    private static void cancel(ServerPlayer player,UUID nonce){
        var input=EditorNetwork.message("cancel");input.putUUID("NodeDraft",nonce);EditorServer.handle(player,input);
    }
    private static boolean saved(GraphStorage store,UUID id){
        return store.jobs.save().stream().anyMatch(t->((CompoundTag)t).getUUID("Id").equals(id));
    }
    @GameTest(template="flat_plot",timeoutTicks=300)
    public static void queuedNodePreviewKeepsConfirmationAndScopedCancellation(GameTestHelper h){
        var level=h.getLevel();var store=GraphStorage.in(level);var base=h.absolutePos(new BlockPos(2,2,4));
        var player=FakePlayerFactory.get(level,new GameProfile(UUID.randomUUID(),"NodeProtocol"));player.setGameMode(GameType.CREATIVE);
        player.moveTo(base.getX()+6,base.getY()+2,base.getZ());
        for(int x=-2;x<=15;x++)for(int z=-5;z<=5;z++)level.setBlockAndUpdate(base.offset(x,-1,z),Blocks.STONE.defaultBlockState());
        var a=new RoadGraph.Node(UUID.randomUUID(),new Point3(base.getX(),base.getY(),base.getZ()));
        var b=new RoadGraph.Node(UUID.randomUUID(),a.position().add(new Point3(12,0,0)));var curve=RoadCurve.line(a.position(),b.position());
        var profile=StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(s->s.id().equals("r1")).findFirst().orElseThrow();
        var knots=new ArrayList<InterchangeLayout.Knot>();for(int i=0;i<=3;i++)knots.add(new InterchangeLayout.Knot(a.position().mix(b.position(),i/3d),profile.width()));
        var piece=new InterchangeLayout.Piece(UUID.randomUUID(),InterchangeLayout.Style.STACK,0,"定向 A → B",knots,List.of(),0);
        var road=new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),player.getUUID(),a.id(),b.id(),curve.out(),curve.in(),profile,5,RoadGraph.Structure.GROUND).withInterchange(piece));
        store.graph.insert(store.graph.revision(),road);store.spatial.install(road);
        var draft=new NodeEditDraft();draft.beginHandle(new NodeEditDraft.Source(road,store.graph.versionOf(road.edge().id())),true);draft.drag(curve.out().add(new Point3(0,0,.6)));draft.finish();
        var client=new Client();var previous=player.connection;player.connection=new ServerGamePacketListenerImpl(level.getServer(),client,player);
        UUID active=null;
        try{
            var state=new NodeBatchReview();var nonce=state.begin(1);var reply=client.ask(player,prepare(draft,nonce));
            check(reply.getBoolean("Queued")&&!reply.getBoolean("StartRequested")&&reply.hasUUID("JobId"),"Template handle did not enter an unstarted node preview job");
            active=reply.getUUID("JobId");var staleJob=active;
            // Cancel before delivering the queued reply: no JobId is known to the UI yet.
            cancel(player,state.abandon());check(!saved(store,active),"Cancel before reply left the unstarted node job alive");
            check(!state.queued(1,active)&&store.graph.segment(road.edge().id()).equals(road),"Late queued reply restored a cancelled batch or preview changed the graph");
            nonce=state.begin(2);reply=client.ask(player,prepare(draft,nonce));active=reply.getUUID("JobId");
            check(!active.equals(staleJob)&&state.queued(2,active)&&state.job().equals(active),"New node preview lost its distinct job ID");
            var planned=store.jobs.command(player,store,job(active,"list"),new CompoundTag());
            var stranger=FakePlayerFactory.get(level,new GameProfile(UUID.randomUUID(),"OtherNodeUser"));stranger.setGameMode(GameType.CREATIVE);
            cancel(stranger,nonce);check(saved(store,active),"Another player cancelled this node preview");
            for(int i=0;i<40&&planned.phase==ConstructionJobs.Phase.PLAN&&!planned.paused;i++){
                if(planned.needed!=null)for(long key:planned.needed)level.getChunk(ChunkPos.getX(key),ChunkPos.getZ(key));
                ConstructionJobs.advance(level,store,player,planned);
            }
            check(!planned.paused&&planned.phase==ConstructionJobs.Phase.REVIEW,"Node preview failed to reach review: "+planned.message);
            check(store.graph.segment(road.edge().id()).equals(road)&&planned.applied==0&&!planned.buildWhenClear,"Planning began writing before explicit confirmation");
            reply=client.poll(player,job(active,"list"));
            check(reply.getString("Phase").equals("REVIEW")&&!reply.getList("LanePreviewRoads",Tag.TAG_COMPOUND).isEmpty(),"Completed node preview omitted its real final road mesh");
            check(state.ready(client.request),"Queued node preview never became confirmable");state.submit(client.request+1);
            check(state.abandon()==null&&state.committing(),"UI accepted cancellation while build confirmation was in flight");
            reply=client.ask(player,job(active,"build"));
            check(reply.getString("Phase").equals("BUILD")&&planned.phase==ConstructionJobs.Phase.BUILD,"Explicit node confirmation did not reach server BUILD");
            cancel(player,nonce);check(saved(store,active)&&planned.phase==ConstructionJobs.Phase.BUILD,"A stale preview cancellation discarded an already accepted build");
            state.complete(client.request);check(!state.active(),"Build acknowledgement did not finish the node UI transaction");
        }finally{
            if(active!=null&&saved(store,active)){var stop=job(active,"cancel");store.jobs.command(player,store,stop,new CompoundTag());}
            player.connection=previous;
            var remaining=store.graph.segment(road.edge().id());if(remaining!=null){store.graph.remove(store.graph.revision(),road.edge().id(),player.getUUID());store.spatial.remove(road.edge().id());}
        }
        h.succeed();
    }
    private NodeBatchProtocolTests(){}
}
