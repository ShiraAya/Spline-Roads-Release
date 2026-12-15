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
import net.minecraft.world.level.GameType;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.gametest.*;

/** Four independent asymmetric roads. Packets bypass client-side filtering by design. */
@GameTestHolder("splineroads") @PrefixGameTestTemplate(false)
public final class UltraPolicyTests {
    private static final class Client extends Connection {
        long sequence;
        CompoundTag reply;
        Client(){super(PacketFlow.SERVERBOUND);}
        @Override public void send(Packet<?> packet){
            if(!(packet instanceof ClientboundCustomPayloadPacket frame)||!frame.getIdentifier().toString().equals("splineroads:editor"))return;
            var bytes=frame.getData();
            try{
                if(bytes.readVarInt()!=1)throw new AssertionError("Unexpected editor reply");
                var tag=bytes.readNbt();
                if(tag!=null&&tag.getString("Action").equals("status")&&tag.getLong("Request")==sequence)reply=tag;
            }finally{bytes.release();}
        }
        void reject(ServerPlayer player,CompoundTag request){
            reply=null;request.putLong("Request",++sequence);
            EditorServer.handle(player,request);
            if(reply==null||!reply.getBoolean("Error")||!(request.getString("Op").equals("interchange")?InterchangeLayout.SLOW_ROAD_HINT:NewRampPolicy.REASON).equals(reply.getString("Text"))
                    ||reply.hasUUID("JobId")||reply.hasUUID("Inspection")||reply.hasUUID("BatchToken")||reply.hasUUID("Token"))
                throw new AssertionError("Unsafe response to "+request.getString("Op")+" / "+reply);
        }
    }

    private static RoadGraph.Segment road(UUID owner,CrossSection section,Point3 center){
        var a=new RoadGraph.Node(UUID.randomUUID(),center.add(new Point3(-32,0,0)));
        var b=new RoadGraph.Node(UUID.randomUUID(),center.add(new Point3(32,0,0)));
        var curve=RoadCurve.line(a.position(),b.position());
        return new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),owner,a.id(),b.id(),
            curve.out(),curve.in(),section,5,RoadGraph.Structure.AUTO));
    }

    public static List<RoadGraph.Segment> build(ServerPlayer player,Point3 center){
        var roads=new ArrayList<RoadGraph.Segment>();
        for(int i=0;i<4;i++){
            boolean left=i%2==0;
            var bands=new ArrayList<>(CrossSection.TWO_LANE.bands());
            var flow=i<2?CrossSection.Flow.NONE:left?CrossSection.Flow.REVERSE:CrossSection.Flow.FORWARD;
            bands.add(left?0:bands.size(),StandardSections.band("custom",i<2?CrossSection.Kind.WALK:CrossSection.Kind.CYCLE,flow,2));
            roads.add(road(player.getUUID(),new CrossSection("ultra_"+i,1,bands),center.add(new Point3(0,0,i*20-30))));
        }
        roads.add(road(player.getUUID(),CrossSection.TWO_LANE,center.add(new Point3(0,0,50))));
        DiamondFeedbackFixture.build(player,new EditHistory.Change(UUID.randomUUID(),List.of(),roads));
        return roads;
    }

    private static void oldSave(GameTestHelper h,ServerPlayer player,RoadGraph.Segment host,FreeRampDraft draft){
        // A legacy completed mainline and a ramp retain their data. Its unconfirmed duplicate must be refused.
        var line=host.edge();double width=line.profile().width();
        var knots=List.of(new InterchangeLayout.Knot(host.start().position(),width),new InterchangeLayout.Knot(host.end().position(),width));
        var piece=new InterchangeLayout.Piece(UUID.randomUUID(),InterchangeLayout.Style.CLOVERLEAF,0,"主路 1",knots,List.of(),3);
        var old=new RoadGraph.Segment(host.start(),host.end(),line.withInterchange(piece));
        var segment=road(player.getUUID(),draft.profile(),host.start().position().add(new Point3(32,0,42)));
        var ramp=new RoadGraph.Segment(segment.start(),segment.end(),segment.edge().withAlignment(draft.alignmentId()).withFreeRamp(draft));
        var edges=new ListTag();edges.add(GraphStorage.writeSegment(old));edges.add(GraphStorage.writeSegment(ramp));
        var saved=new CompoundTag();saved.putInt("Schema",1);saved.putLong("Revision",2);saved.put("Edges",edges);
        var pending=new CompoundTag();pending.putUUID("Id",UUID.randomUUID());pending.putUUID("Owner",player.getUUID());
        pending.putString("Phase","REVIEW");pending.putString("Speed","BALANCED");pending.putInt("RemovalCount",0);
        pending.putLong("Revision",2);pending.put("Sections",edges.copy());
        var edit=EditorNetwork.message("batchPrepare");edit.putString("Op","interchange");pending.put("EditRequest",edit);
        var jobs=new ListTag();jobs.add(pending);saved.put("Jobs",jobs);
        var restored=GraphStorage.read(saved);
        try{
            h.assertTrue(old.equals(restored.graph.segment(line.id()))&&ramp.equals(restored.graph.segment(ramp.edge().id())),
                "既有慢行立交或匝道读档后发生变化");
            NewRampPolicy.requireDraft(restored.graph,draft);
            var build=EditorNetwork.message("draftJob");build.putUUID("JobId",pending.getUUID("Id"));build.putString("Op","build");
            try{restored.jobs.command(player,restored,build,new CompoundTag());h.fail("旧待审任务绕过了施工校验");}
            catch(IllegalArgumentException expected){h.assertTrue(InterchangeLayout.SLOW_ROAD_HINT.equals(expected.getMessage()),"旧任务拒绝原因不明");}
            h.assertTrue(restored.jobs.save().getCompound(0).getString("Phase").equals("REVIEW"),"旧草稿进入施工状态");
        }finally{restored.spatial.close();}
    }

    @GameTest(template="flat_plot",batch="ultra_new_ramp_policy",timeoutTicks=400)
    public static void slowRoadsCannotBeginUnsupportedInterchangeOrRamp(GameTestHelper h){
        var level=h.getLevel();var store=GraphStorage.in(level);
        var pos=h.absolutePos(BlockPos.ZERO).offset(1200,0,1400);
        var center=new Point3(pos.getX(),level.getMinBuildHeight()+4,pos.getZ());
        var player=FakePlayerFactory.get(level,new GameProfile(UUID.randomUUID(),"SRUltraPolicy"));
        player.setGameMode(GameType.CREATIVE);player.moveTo(center.x(),center.y()+10,center.z());
        var client=new Client();var prior=player.connection;
        player.connection=new ServerGamePacketListenerImpl(level.getServer(),client,player);
        try{
            var fixtures=build(player,center);var clean=fixtures.get(4);
            var revision=store.graph.revision();var before=store.jobs.save();var transaction=store.lastTerrainTransaction;
            for(var host:fixtures.subList(0,4)){
                for(var style:InterchangeLayout.Style.values())for(boolean preview:new boolean[]{true,false}){
                    if(style.supportsSlowRoads(false))continue;
                    var request=EditorNetwork.message("batchPrepare");request.putString("Op","interchange");
                    request.putString("Style",style.name());request.putBoolean("LayoutPreview",preview);request.putBoolean("ManualQueue",!preview);
                    var selected=new ListTag();
                    for(var road:List.of(clean,host)){
                        var row=new CompoundTag();row.putUUID("Id",road.edge().id());
                        row.putLong("Version",store.graph.versionOf(road.edge().id()));selected.add(row);
                    }
                    request.put("Selected",selected);client.reject(player,request);
                }
                var node=new TerminalSpec(TerminalKind.FREE_NODE,null,null,0,"",0,TaperMode.AUXILIARY,32,14,host.end().position(),host.end().id());
                var lane=new TerminalSpec(TerminalKind.LANE_TAPER,null,host.edge().alignment(),30,"forward",1,TaperMode.AUXILIARY,32,14,host.start().position(),null);
                var free=TerminalSpec.free(center.add(new Point3(100,0,80)));
                var original=new FreeRampDraft(UUID.randomUUID(),node,free,List.of(),RampOptions.standardSection(),RoadGraph.Structure.AUTO,5,true,false);
                for(var draft:List.of(original,original.withStartTerminal(free).withEndTerminal(lane))){
                    var request=EditorNetwork.message("batchPrepare");request.putString("Op","freeRamp");request.putUUID("DraftId",UUID.randomUUID());
                    request.put("FreeRampDraft",FreeRampCodec.write(draft));client.reject(player,request);
                }
                var legacy=GraphStorage.writeSegment(road(player.getUUID(),original.profile(),center.add(new Point3(0,0,70))));
                legacy.remove("From");legacy.remove("To");
                legacy.putString("Action","prepare");legacy.putBoolean("FreeRampPort",true);
                legacy.put("StartPick",GraphStorage.choice(new LaneJunctions.Choice(host.edge().id(),"forward",0,store.graph.versionOf(host.edge().id()))));
                client.reject(player,legacy);
                oldSave(h,player,host,original);
            }
            for(var style:InterchangeLayout.Style.values())if(!style.supportsSlowRoads(true)){
                for(boolean preview:new boolean[]{true,false}){
                    var request=EditorNetwork.message("batchPrepare");request.putString("Op","interchange");
                    request.putString("Style",style.name());request.putBoolean("Place",true);
                    request.putBoolean("LayoutPreview",preview);request.putBoolean("ManualQueue",!preview);
                    request.put("Center",GraphStorage.point(center));
                    InterchangeOptions.write(request,new InterchangeLayout.Options(4,CrossSection.RoadClass.ORDINARY,
                            InterchangeLayout.Divider.YELLOW,false,preview,!preview));
                    client.reject(player,request);
                }
            }
            h.assertTrue(revision==store.graph.revision()&&before.equals(store.jobs.save())
                &&Objects.equals(transaction,store.lastTerrainTransaction),"被拒绝的请求修改了道路、施工队列或地形事务");
            System.out.println("ULTRA_POLICY packets="+client.sequence+" oldSaveCases=4 graphUnchanged=true queueUnchanged=true");
            h.succeed();
        }finally{player.connection=prior;}
    }
    private UltraPolicyTests(){}
}
