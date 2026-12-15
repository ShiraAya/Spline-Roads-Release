package com.sora.splineroads.editor;

import com.mojang.authlib.GameProfile;
import com.sora.splineroads.graph.*;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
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
public final class SlipPreviewFlowTests {
    /** Capture actual SimpleChannel frames, including its discriminator and NBT encoding. */
    private static final class Client extends Connection {
        final PreviewTransfer transfer=new PreviewTransfer();
        CompoundTag result;
        long request;
        int parts,wire;
        Client(){super(PacketFlow.SERVERBOUND);}
        @Override public void send(Packet<?> packet){
            if(!(packet instanceof ClientboundCustomPayloadPacket message)||!message.getIdentifier().toString().equals("splineroads:editor"))return;
            var body=message.getData();
            try{
                int size=body.readableBytes();require(size<1_000_000,"Oversized editor network frame "+size);
                require(body.readVarInt()==1,"Expected an editor reply");var tag=body.readNbt();
                if(tag==null||!tag.getString("Action").equals("status")||tag.getLong("Request")!=request)return;
                parts++;wire+=size;result=tag.contains("PreviewPart")?transfer.receive(tag):tag;
            }finally{body.release();}
        }
        CompoundTag ask(ServerPlayer p,CompoundTag tag){
            result=null;wire=parts=0;transfer.reset();tag.putLong("Request",++request);EditorServer.handle(p,tag);
            require(result!=null&&!result.getBoolean("Error"),"Server rejected "+tag.getString("Action")+" "+(result==null?"missing response":result.getString("Text")));return result;
        }
    }
    private static void require(boolean valid,String text){if(!valid)throw new AssertionError(text);}
    private static CompoundTag prepare(GraphStorage store,RoadJunctions.Hub hub,SlipTurns.Choice dir,UUID draft){
        var t=EditorNetwork.message("batchPrepare");t.putString("Op","slip");t.putUUID("DraftId",draft);t.putUUID("Node",hub.node().id());t.putUUID("Main",dir.from());t.putUUID("ToArm",dir.to());
        var selected=new ListTag();for(var id:hub.cuts().keySet()){var row=new CompoundTag();row.putUUID("Id",id);row.putLong("Version",store.graph.versionOf(id));selected.add(row);}t.put("Selected",selected);return t;
    }
    private static CompoundTag job(UUID id,String op){var t=EditorNetwork.message("draftJob");t.putString("Op",op);t.putUUID("JobId",id);t.putBoolean("Details",true);if(op.equals("list"))t.putBoolean("SlipPreview",true);return t;}
    private static byte[] encode(CompoundTag tag)throws Exception{var bytes=new ByteArrayOutputStream();try(var data=new DataOutputStream(bytes)){NbtIo.write(tag,data);}return bytes.toByteArray();}
    private static void validatePreview(CompoundTag t){
        var rows=t.getList("LanePreviewRoads",Tag.TAG_COMPOUND);require(!rows.isEmpty()&&!t.contains("PreviewSegments"),"Missing lane mesh or duplicate preview");
        require(rows.stream().map(x->GraphStorage.readSegment((CompoundTag)x)).anyMatch(s->s.edge().form()!=null),"Missing slip geometry");
    }
    private static CompoundTag large(Client client,ServerPlayer player,CompoundTag preview)throws Exception{
        // Old clients received the same heavy geometry in both preview lists. Include enough roads to cross the channel limit.
        var payload=preview.copy();var rows=payload.getList("LanePreviewRoads",Tag.TAG_COMPOUND);var expanded=new ListTag();
        do{for(var road:rows)expanded.add(road.copy());payload.put("PreviewSegments",expanded);}while(encode(payload).length<=1_000_000);
        var parts=new ArrayList<CompoundTag>();PreviewTransfer.send(payload,parts::add);var transfer=new PreviewTransfer();CompoundTag joined=null;
        for(int i=0;i<parts.size();i++){var part=parts.get(i);require(encode(part).length<1_000_000,"Fragment too large");joined=transfer.receive(part);require((i==parts.size()-1)==(joined!=null),"Incomplete preview published");}
        require(payload.equals(joined)&&parts.size()>1,"Reassembled preview changed");
        client.parts=client.wire=0;client.result=null;client.transfer.reset();
        EditorNetwork.tell(player,payload);
        require(payload.equals(client.result)&&client.parts==parts.size(),"Large reply failed on the live Forge channel");
        System.out.println("SLIP_LARGE bytes="+encode(payload).length+" parts="+client.parts+" wire="+client.wire);
        try{new PreviewTransfer().receive(parts.get(1));throw new AssertionError("Missing first part accepted");}catch(IllegalArgumentException expected){}
        return client.result;
    }
    private static CompoundTag ready(Client client,ServerPlayer player,GraphStorage store,CompoundTag reply){
        if(!reply.getBoolean("Queued"))return reply;
        var req=job(reply.getUUID("JobId"),"list");var planned=store.jobs.command(player,store,req,new CompoundTag());
        for(int i=0;i<250&&planned.phase==ConstructionJobs.Phase.PLAN&&!planned.paused;i++){
            if(planned.needed!=null)for(long k:planned.needed)player.serverLevel().getChunk(ChunkPos.getX(k),ChunkPos.getZ(k));
            ConstructionJobs.advance(player.serverLevel(),store,player,planned);
        }
        var ready=client.ask(player,req);require(!ready.getBoolean("Paused")&&ready.getString("Phase").equals("REVIEW"),"Queued direction refused: "+ready.getString("ErrorText")+" phase="+ready.getString("Phase"));
        return ready;
    }
    private static BlockPos clearableCell(ServerPlayer player,EditHistory.Change plan){
        var level=player.serverLevel();
        var stone=new TerrainEdits.State(Blocks.STONE.defaultBlockState(),null);
        for(var road:plan.after()){
            int sampleY=(int)Math.floor(road.start().position().y())+1;
            var geometry=SpatialRoads.Geometry.of(road);
            var trial=TerrainEdits.plan(player,geometry,pos->{
                var actual=TerrainEdits.State.at(level,pos);
                boolean sample=pos.getY()==sampleY&&(pos.getX()&3)==0&&(pos.getZ()&3)==0;
                return sample&&actual.block().isAir()?stone:actual;
            });
            for(var delta:trial)if(delta.before()==stone&&delta.after().block().isAir()&&level.getBlockState(delta.pos()).isAir())
                return delta.pos();
        }
        throw new AssertionError("No open cell in the turn clearance can host the terrain-review fixture");
    }
    @GameTest(template="flat_plot",timeoutTicks=1200)
    public static void angledJunctionPreviewAndCommit(GameTestHelper helper)throws Exception{
        var world=helper.getLevel();var store=GraphStorage.in(world);var at=helper.absolutePos(BlockPos.ZERO);
        int x=at.getX()+28480,z=at.getZ()+27468;world.getChunk(x>>4,z>>4);
        double y=Math.max(world.getMinBuildHeight()+8,world.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,x,z));
        var n=new RoadGraph.Node(UUID.randomUUID(),new Point3(x+.5,y,z+.5));
        var p=FakePlayerFactory.get(world,new GameProfile(UUID.randomUUID(),"SlipFlow"));p.setGameMode(GameType.CREATIVE);
        var section=StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(s->s.id().equals("o6_green")).findFirst().orElseThrow();
        for(var d:List.of(new int[]{100,50},new int[]{-100,-50},new int[]{-50,100})){var arm=FourthRoundTests.arm(n,d[0],d[1],p.getUUID(),section);store.graph.insert(store.graph.revision(),arm);store.spatial.install(arm);}
        verify(world,p,store.spatial.hub(n.id()),true);helper.succeed();
    }
    static void verify(net.minecraft.server.level.ServerLevel level,ServerPlayer player,RoadJunctions.Hub hub,boolean terrain)throws Exception{
        var store=GraphStorage.in(level);player.setGameMode(GameType.CREATIVE);var center=hub.node().position();player.moveTo(center.x(),center.y()+1,center.z());
        var client=new Client();var original=player.connection;player.connection=new ServerGamePacketListenerImpl(level.getServer(),client,player);
        try{
            var approaches=store.spatial.incident(hub.node().id()).stream().map(store.graph::segment).toList();var choices=SlipTurns.choices(hub,approaches,false);require(choices.size()>=2,"No alternate turn direction");
            var draft=UUID.randomUUID();var q1=prepare(store,hub,choices.get(0),draft);var q2=prepare(store,hub,choices.get(1),draft);var epoch=store.graph.revision();
            if(terrain){
                var cold=prepare(store,hub,choices.get(0),UUID.randomUUID());var queued=client.ask(player,cold);
                require(queued.getBoolean("Queued")&&!queued.getBoolean("StartRequested"),"Unloaded turn did not enter background preview");
                var id=queued.getUUID("JobId");var planning=client.ask(player,job(id,"list"));require(planning.getString("Phase").equals("PLAN"),"Cold request bypassed plan");
                var reviewed=ready(client,player,store,queued);validatePreview(reviewed);
                require(store.graph.revision()==epoch,"Cold preview executed before the first confirm");
                var cancel=job(id,"cancel");cancel.putString("Action","job");client.ask(player,cancel);
                System.out.println("SLIP_COLD queued=true loaded=true reviewed=true build=false");
            }
            for(var arm:approaches)for(long k:store.spatial.get(arm.edge().id()).chunks()){
                int cx=ChunkPos.getX(k),cz=ChunkPos.getZ(k);for(int z=cz-1;z<=cz+1;z++)for(int x=cx-1;x<=cx+1;x++)level.getChunk(x,z);
            }
            for(var q:List.of(q1,q2)){EditHistory.Change plan;
                while(true){try{plan=EditorServer.changes(player,store,q.copy());break;}catch(BuildWorkload.NeedsChunks missing){level.getChunk(ChunkPos.getX(missing.chunk),ChunkPos.getZ(missing.chunk));}}
                for(var s:java.util.stream.Stream.concat(plan.before().stream(),plan.after().stream()).toList())for(long k:SpatialRoads.Geometry.of(s).chunks()){
                int cx=ChunkPos.getX(k),cz=ChunkPos.getZ(k);for(int z=cz-1;z<=cz+1;z++)for(int x=cx-1;x<=cx+1;x++)level.getChunk(x,z);}}
            var first=client.ask(player,q1.copy());
            first=ready(client,player,store,first);validatePreview(first);
            System.out.println("SLIP_DIRECTION first="+choices.get(0).label()+" route="+(first.hasUUID("BatchToken")?"immediate":"queued")+" frames="+client.parts+" bytes="+client.wire);
            // Seed the background path for the synthetic case independently of the live workload estimate.
            if(terrain)store.jobs.enqueueSlipSurvey(player,store,q2,new CompoundTag());
            var second=ready(client,player,store,client.ask(player,q2.copy()));validatePreview(second);
            if(terrain)require(second.hasUUID("JobId"),"Direction change did not reach background review");
            if(first.hasUUID("BatchToken")&&second.hasUUID("BatchToken"))require(!first.getUUID("BatchToken").equals(second.getUUID("BatchToken")),"Direction change kept previous token");
            if(first.hasUUID("JobId")&&second.hasUUID("JobId"))require(!first.getUUID("JobId").equals(second.getUUID("JobId")),"Direction change kept previous job");
            System.out.println("SLIP_DIRECTION second="+choices.get(1).label()+" route="+(second.hasUUID("BatchToken")?"immediate":"queued")+" frames="+client.parts+" bytes="+client.wire);second=large(client,player,second);
            require(store.graph.revision()==epoch,"Direction choice changed world");
            if(!terrain){
                if(second.hasUUID("BatchToken")){var commit=EditorNetwork.message("batchCommit");commit.putUUID("Token",second.getUUID("BatchToken"));client.ask(player,commit);}
                else{var id=second.getUUID("JobId");var planned=store.jobs.command(player,store,job(id,"list"),new CompoundTag());var started=client.ask(player,job(id,"startDraft"));if(started.getString("Phase").equals("REVIEW"))client.ask(player,job(id,"build"));for(int i=0;i<200&&planned.phase==ConstructionJobs.Phase.BUILD;i++){if(planned.needed!=null)for(long k:planned.needed)level.getChunk(ChunkPos.getX(k),ChunkPos.getZ(k));ConstructionJobs.advance(level,store,player,planned);require(!planned.paused,planned.message);}}
                require(store.graph.revision()>epoch,"Confirm did not build");return;
            }
            if(second.hasUUID("JobId")){
                var cancel=job(second.getUUID("JobId"),"cancel");cancel.putString("Action","job");client.ask(player,cancel);
            }
            var changedTerrain=prepare(store,hub,choices.get(1),UUID.randomUUID());
            var candidate=EditorServer.changes(player,store,changedTerrain.copy());
            var obstruction=clearableCell(player,candidate);
            require(level.setBlockAndUpdate(obstruction,Blocks.STONE.defaultBlockState()),"Failed to install terrain-review obstruction");
            // Editing the terrain starts a fresh draft, even when the previous direction reached REVIEW in the background.
            var enqueued=new CompoundTag();var planned=store.jobs.enqueueEdit(player,store,candidate,changedTerrain,enqueued);
            require(planned.phase==ConstructionJobs.Phase.PLAN&&planned.steps.isEmpty(),"Obstructed direction reused a completed survey");
            var queued=client.ask(player,changedTerrain.copy());require(queued.getBoolean("Queued")&&queued.getUUID("JobId").equals(planned.id),"No queued preview handle");
            planned.paused=true;planned.message="地形采样越过世界边界";var paused=client.ask(player,job(planned.id,"list"));require(paused.getBoolean("Paused")&&paused.getString("ErrorText").equals(planned.message)&&!paused.contains("LanePreviewRoads"),"Paused job returned an applicable preview");planned.paused=false;planned.message="";
            for(int i=0;i<100&&planned.phase==ConstructionJobs.Phase.PLAN;i++){
                if(planned.needed!=null)for(long k:planned.needed)level.getChunk(ChunkPos.getX(k),ChunkPos.getZ(k));ConstructionJobs.advance(level,store,player,planned);require(!planned.paused,"Planning paused: "+planned.message);}
            var reviewed=client.ask(player,job(planned.id,"list"));require(reviewed.getString("Phase").equals("REVIEW"),"Queued preview never became ready");validatePreview(reviewed);require(reviewed.getInt("Count")>0&&planned.deltas().stream().anyMatch(d->d.pos().equals(obstruction)&&d.before().block().is(Blocks.STONE)&&d.after().block().isAir()),"Fresh preview missed the clearance obstruction at "+obstruction);
            planned.draft=null; // Previous editor builds omitted DraftId on queued lane-rule edits.
            var start=client.ask(player,job(planned.id,"startDraft"));require(start.getString("Phase").equals("REVIEW")&&store.graph.revision()==epoch&&level.getBlockState(obstruction).is(Blocks.STONE),"Draft confirmation modified terrain before authorization");
            var authorized=client.ask(player,job(planned.id,"build"));require(authorized.getString("Phase").equals("BUILD"),"Terrain confirmation did not start construction");
            for(int i=0;i<100&&planned.phase==ConstructionJobs.Phase.BUILD;i++){ConstructionJobs.advance(level,store,player,planned);require(!planned.paused,planned.message);}
            require(planned.phase==ConstructionJobs.Phase.DONE&&store.graph.revision()>epoch&&!level.getBlockState(obstruction).is(Blocks.STONE),"Confirmed turn did not clear the surveyed obstruction");System.out.println("SLIP_QUEUED reviewed="+reviewed.getInt("Count")+" paused-error=true confirmed=true");
        }finally{player.connection=original;}
    }
}
