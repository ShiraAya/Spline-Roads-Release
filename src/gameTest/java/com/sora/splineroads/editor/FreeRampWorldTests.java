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
import net.minecraft.server.level.TicketType;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.*;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.gametest.*;

/** Actual editor packets, terrain transaction, saved definition and one-step history. */
@GameTestHolder("sr_free_ramp") @PrefixGameTestTemplate(false)
public final class FreeRampWorldTests {
    private static final TicketType<UUID> FIXTURE_TICKET=TicketType.create("sr_free_ramp_world_fixture",UUID::compareTo);
    static final class Client extends Connection {
        final PreviewTransfer fragments=new PreviewTransfer();CompoundTag reply;long request;
        final Set<UUID> queuedJobs=new LinkedHashSet<>();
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
        CompoundTag ask(ServerPlayer player,CompoundTag command){
            reply=null;fragments.reset();command.putLong("Request",++request);EditorServer.handle(player,command);
            if(reply==null||reply.getBoolean("Error"))throw new AssertionError("Free ramp editor request rejected: "+status(reply));
            if(reply.hasUUID("JobId"))queuedJobs.add(reply.getUUID("JobId"));
            return reply;
        }
        void discardUncommitted(ServerPlayer player,GraphStorage store){
            for(var id:queuedJobs){
                var job=store.jobs.command(player,store,jobCommand(id,"list"),new CompoundTag());
                if(job!=null&&job.applied==0&&job.phase!=ConstructionJobs.Phase.DONE&&job.phase!=ConstructionJobs.Phase.CANCELLED)
                    store.jobs.command(player,store,jobCommand(id,"cancel"),new CompoundTag());
            }
            TerrainJournal.finishQueued(player.serverLevel());
        }
    }
    @GameTest(template="flat_plot",batch="free_ramp_atomic",timeoutTicks=200000)
    public static void freeRampBuildReeditSaveUndoAndRedoAreAtomic(GameTestHelper h)throws Exception{
        var exercise=new AtomicCase(h);exercise.begin();
    }
    @GameTest(template="flat_plot",batch="free_ramp_background",timeoutTicks=200000)
    public static void coldRampPlansInBackgroundThenCommitsOnce(GameTestHelper h)throws Exception{
        var exercise=new BackgroundCase(h);
        try{exercise.begin();}catch(RuntimeException|Error failure){exercise.release();throw failure;}
    }
    @GameTest(template="flat_plot",batch="free_ramp_mouths",timeoutTicks=200000)
    public static void nearbyEntryAndExitKeepSocketsThroughRealPreviewAndReedit(GameTestHelper h)throws Exception{
        var exercise=new MouthCase(h);exercise.begin();
    }
    @GameTest(template="flat_plot",batch="free_ramp_direction_drop",timeoutTicks=200000)
    public static void fullDirectionBorrowConvertsMainlineAndUndoRestoresBothDirections(GameTestHelper h)throws Exception{
        new DirectionBorrowCase(h,false).begin();
    }
    @GameTest(template="flat_plot",batch="free_ramp_reverse_arrival",timeoutTicks=200000)
    public static void oppositeBorrowArrivalMakesOneWayHostTwoWayAndRetainsIntent(GameTestHelper h)throws Exception{
        new DirectionBorrowCase(h,true).begin();
    }
    /** The live workload estimate may legitimately choose a queued preview,
     * even with loaded chunks. Each tick advances one real bounded job unit. */
    private abstract static class Scenario {
        final GameTestHelper helper;final net.minecraft.server.level.ServerLevel level;final GraphStorage store;
        final ServerPlayer player;final Client client=new Client();final ServerGamePacketListenerImpl prior;
        final Map<UUID,ServerPlayer> registeredPlayers;final ServerPlayer priorRegistered;
        final Point3 base;final Deque<Runnable> actions=new ArrayDeque<>();
        final Set<Long> heldChunks=new HashSet<>();
        final long began=System.nanoTime();
        CompoundTag preview;ConstructionJobs.Job waiting;ConstructionJobs.Phase target;Runnable completed;
        boolean finished;int ticks;
        @SuppressWarnings("unchecked")
        Scenario(GameTestHelper helper,String name,int dx,int dz)throws ReflectiveOperationException{
            this.helper=helper;level=helper.getLevel();store=GraphStorage.in(level);
            var origin=helper.absolutePos(BlockPos.ZERO).offset(dx,0,dz);base=new Point3(origin.getX(),level.getMinBuildHeight()+4.25,origin.getZ());
            player=FakePlayerFactory.get(level,new GameProfile(UUID.randomUUID(),name));player.setGameMode(GameType.CREATIVE);
            player.moveTo(base.x()+100,base.y()+14,base.z()+40);
            var field=net.minecraft.server.players.PlayerList.class.getDeclaredField("playersByUUID");field.setAccessible(true);
            registeredPlayers=(Map<UUID,ServerPlayer>)field.get(level.getServer().getPlayerList());priorRegistered=registeredPlayers.put(player.getUUID(),player);
            prior=player.connection;player.connection=new ServerGamePacketListenerImpl(level.getServer(),client,player);
        }
        void begin(){helper.onEachTick(this::tick);}
        void tick(){
            if(finished)return;
            try{
                // Headless GameTest accelerates empty ticks while the pure
                // native-deck worker runs. Bound real time, not callback count.
                ticks++;if(System.nanoTime()-began>120_000_000_000L)throw new AssertionError("free-ramp world scenario exceeded 120 seconds: "+jobStatus(waiting)+"; "+status(preview));
                if(waiting!=null){
                    if(waiting.paused)throw new AssertionError("free-ramp job paused before "+target+": "+jobStatus(waiting));
                    if(waiting.phase!=target){
                        if(!waiting.active())throw new AssertionError("free-ramp job cannot reach "+target+": "+jobStatus(waiting));
                        int loaded=0;
                        if(waiting.needed!=null)for(long key:waiting.needed)
                            if(level.getChunkSource().getChunkNow(ChunkPos.getX(key),ChunkPos.getZ(key))==null){
                                level.getChunk(ChunkPos.getX(key),ChunkPos.getZ(key));if(++loaded==8)break;
                            }
                        ConstructionJobs.advance(level,store,player,waiting);TerrainJournal.finishQueued(level);
                        if(waiting.paused)throw new AssertionError("free-ramp job paused before "+target+": "+jobStatus(waiting));
                        if(waiting.phase!=target)return;
                    }
                    var callback=completed;waiting=null;target=null;completed=null;callback.run();return;
                }
                var action=actions.pollFirst();
                if(action==null){release();helper.succeed();}else action.run();
            }catch(Throwable failure){
                try{release();}catch(Throwable cleanup){failure.addSuppressed(cleanup);}
                failure.printStackTrace();helper.fail(failure+"; "+jobStatus(waiting)+"; "+status(preview));
            }
        }
        void waitFor(ConstructionJobs.Job job,ConstructionJobs.Phase phase,Runnable callback){
            if(job==null)throw new AssertionError("missing free-ramp job while waiting for "+phase+": "+status(preview));
            waiting=job;target=phase;completed=callback;
        }
        void install(List<RoadGraph.Segment> roads,boolean structures){
            hold(roads);var change=new EditHistory.Change(UUID.randomUUID(),List.of(),roads);
            if(structures)change=EditorServer.planStructures(level,store,change);
            hold(change);var geometry=EditorServer.validateChange(player,store,change);
            change=TerrainEdits.prepare(player,store,change,geometry);EditorServer.applyChange(player,store,store.graph.revision(),change,geometry);EditorServer.checkpoint(player,change);
        }
        void prepare(FreeRampDraft draft){
            var plan=FreeRampPlanner.plan(store.graph,player.getUUID(),draft);hold(plan.before());hold(plan.after());
            var request=EditorNetwork.message("batchPrepare");request.putString("Op","freeRamp");request.put("FreeRampDraft",FreeRampCodec.write(draft));
            var versions=new ListTag();var seen=new HashSet<UUID>();
            for(var terminal:List.of(draft.startTerminal(),draft.endTerminal())){
                var id=terminal.hostRoadId();if(id==null||!seen.add(id)||store.graph.segment(id)==null)continue;
                var row=new CompoundTag();row.putUUID("Id",id);row.putLong("Version",store.graph.versionOf(id));versions.add(row);
            }
            request.put("HostVersions",versions);prepare(request,true);
        }
        void prepare(CompoundTag request,boolean ramp){
            long revision=store.graph.revision();var before=owned(store,player.getUUID());
            hold(before.values());
            preview=client.ask(player,request);
            if(preview.hasUUID("BatchToken")){
                holdPreview();
                helper.assertTrue(!ramp||preview.getBoolean("FreeRamp"),"free-ramp preview lost its tool context: "+status(preview));
                helper.assertTrue(store.graph.revision()==revision&&owned(store,player.getUUID()).equals(before),"batch preview changed live topology");return;
            }
            if(!preview.getBoolean("Queued")||!preview.hasUUID("JobId")||ramp&&!preview.getBoolean("FreeRamp"))
                throw new AssertionError("preview has neither a batch nor a planning job: "+status(preview));
            var queued=preview.copy();var job=store.jobs.command(player,store,jobCommand(preview.getUUID("JobId"),"list"),new CompoundTag());
            waitFor(job,ConstructionJobs.Phase.REVIEW,()->{
                helper.assertTrue(store.graph.revision()==revision&&owned(store,player.getUUID()).equals(before),"background preview changed live topology before confirmation");
                preview=client.ask(player,jobCommand(job.id,"list"));
                for(var step:job.steps)hold(step);holdPreview();
                helper.assertTrue(preview.getString("Phase").equals("REVIEW")&&(!ramp||preview.getBoolean("FreeRamp")&&!preview.getList("PreviewSegments",Tag.TAG_COMPOUND).isEmpty())&&job.steps.size()==1,
                        "review did not retain one complete atomic transaction: "+status(preview)+"; "+jobStatus(job));
                System.out.println("FREE_RAMP_WORLD_PREVIEW "+status(queued)+"; "+jobStatus(job));
            });
        }
        void commit(){
            long revision=store.graph.revision();
            if(preview.hasUUID("BatchToken")){
                var commit=EditorNetwork.message("batchCommit");commit.putUUID("Token",preview.getUUID("BatchToken"));client.ask(player,commit);
                helper.assertTrue(store.graph.revision()==revision+1,"one batch confirmation must commit exactly one graph revision");
            }else{
                var job=store.jobs.command(player,store,jobCommand(preview.getUUID("JobId"),"list"),new CompoundTag());
                client.ask(player,jobCommand(job.id,"build"));
                waitFor(job,ConstructionJobs.Phase.DONE,()->helper.assertTrue(job.applied==1&&store.graph.revision()==revision+1,
                        "one free-ramp confirmation must commit one complete graph transaction: "+jobStatus(job)));
            }
        }
        void history(boolean undo){
            var change=store.history.pending(player.getUUID(),undo);
            if(change.before().isEmpty()&&change.after().isEmpty()){
                var job=store.jobs.command(player,store,jobCommand(change.id(),"list"),new CompoundTag());
                if(job==null)throw new AssertionError("history lost its construction job: "+change.id());
                for(var step:job.steps)hold(step);
                client.ask(player,EditorNetwork.message(undo?"undo":"redo"));
                waitFor(job,undo?ConstructionJobs.Phase.CANCELLED:ConstructionJobs.Phase.DONE,()->{});
            }else{hold(change);client.ask(player,EditorNetwork.message(undo?"undo":"redo"));}
        }
        void holdPreview(){
            for(var key:List.of("PreviewSegments","LanePreviewRoads"))
                for(var row:preview.getList(key,Tag.TAG_COMPOUND))hold(List.of(GraphStorage.readSegment((CompoundTag)row)));
        }
        void hold(EditHistory.Change change){
            hold(change.before());hold(change.after());
            for(var ownership:List.of(change.previous(),change.next(),change.shared()))for(var position:ownership.positions().keySet())
                holdChunk(ChunkPos.asLong(position.getX()>>4,position.getZ()>>4));
        }
        void hold(Collection<RoadGraph.Segment> roads){
            for(var road:roads){
                var chunks=new HashSet<>(SpatialRoads.Geometry.of(road).chunks());
                var installed=store.spatial.get(road.edge().id());if(installed!=null)chunks.addAll(installed.chunks());
                for(long key:chunks)for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++)
                    holdChunk(ChunkPos.asLong(ChunkPos.getX(key)+dx,ChunkPos.getZ(key)+dz));
            }
        }
        void holdChunk(long key){
            var pos=new ChunkPos(key);
            if(heldChunks.add(key))level.getChunkSource().addRegionTicket(FIXTURE_TICKET,pos,0,player.getUUID());
            if(level.getChunkSource().getChunkNow(pos.x,pos.z)==null)level.getChunk(pos.x,pos.z);
        }
        void release(){
            if(finished)return;finished=true;
            try{client.discardUncommitted(player,store);}finally{
                for(long key:heldChunks)level.getChunkSource().removeRegionTicket(FIXTURE_TICKET,new ChunkPos(key),0,player.getUUID());
                heldChunks.clear();
                player.connection=prior;
                if(priorRegistered==null)registeredPlayers.remove(player.getUUID());else registeredPlayers.put(player.getUUID(),priorRegistered);
            }
        }
    }
    private static final class AtomicCase extends Scenario {
        RoadGraph.Segment host,hostBefore;Map<UUID,RoadGraph.Segment> original,created;FreeRampDraft draft,edited;
        AtomicCase(GameTestHelper helper)throws ReflectiveOperationException{
            super(helper,"SRFreeRamp",4100,4300);
            actions.add(this::setup);actions.add(()->prepare(draft));
            actions.add(()->{helper.assertTrue(owned(store,player.getUUID()).equals(original),"preview mutated host topology before confirmation");commit();});
            actions.add(this::verifyCreated);actions.add(()->history(true));
            actions.add(()->helper.assertTrue(owned(store,player.getUUID()).equals(original)&&store.graph.segment(host.edge().id()).equals(hostBefore),"one undo did not restore original unsplit host"));
            actions.add(()->history(false));
            actions.add(()->helper.assertTrue(owned(store,player.getUUID()).equals(created),"one redo did not restore the complete ramp and mainline transaction"));
            actions.add(()->prepare(edited));actions.add(this::commit);
            actions.add(()->{
                var changed=owned(store,player.getUUID()).values().stream().filter(s->s.edge().alignment().equals(draft.alignmentId())).toList();
                helper.assertTrue(changed.stream().allMatch(s->s.edge().freeRamp().startTerminal().hostStation()==64&&s.edge().freeRamp().waypoints().equals(edited.waypoints())),
                        "second edit did not replace the authoritative terminal and waypoint data");
            });
            actions.add(()->history(true));actions.add(()->helper.assertTrue(owned(store,player.getUUID()).equals(created),"undo of second edit did not recover the prior ramp exactly"));
        }
        void setup(){
            host=road(player.getUUID(),base,base.add(new Point3(180,0,0)),profile(3,CrossSection.RoadClass.HIGHWAY));install(List.of(host),false);
            hostBefore=store.graph.segment(host.edge().id());original=owned(store,player.getUUID());
            var lanes=LaneTapers.lanes(host.edge().profile());var lane=lanes.get(lanes.size()-1);
            var start=new TerminalSpec(TerminalKind.LANE_TAPER,host.edge().id(),host.edge().alignment(),48,lane.id(),1,TaperMode.AUXILIARY,32,14,base.add(new Point3(48,0,0)),null);
            var end=new TerminalSpec(TerminalKind.FREE_NODE,null,null,0,"",0,TaperMode.AUXILIARY,32,14,base.add(new Point3(150,0,110)),null);
            draft=new FreeRampDraft(UUID.randomUUID(),start,end,List.of(new RampWaypoint(base.add(new Point3(100,0,70)),ElevationMode.LOCKED_Y,1)),
                    profile(1,CrossSection.RoadClass.RAMP),RoadGraph.Structure.GROUND,5,false,false);
        }
        void verifyCreated(){
            created=owned(store,player.getUUID());var parts=created.values().stream().filter(s->s.edge().alignment().equals(draft.alignmentId())).toList();
            helper.assertTrue(!parts.isEmpty()&&parts.stream().allMatch(s->s.edge().freeRamp()!=null),"commit lost the authored ramp definition");
            for(var part:parts)helper.assertTrue(GraphStorage.readSegment(GraphStorage.writeSegment(part)).equals(part),"saved ramp did not round-trip through real world/history codec");
            var authored=parts.get(0).edge().freeRamp();var start=authored.startTerminal();
            var moved=new TerminalSpec(start.kind(),start.hostRoadId(),start.hostAlignmentId(),64,start.laneId(),start.side(),start.taperMode(),40,start.noseGuardLength(),start.freePosition(),null);
            edited=authored.withStartTerminal(moved).withWaypoints(List.of(new RampWaypoint(base.add(new Point3(110,0,85)),ElevationMode.LOCKED_Y,.8)));
        }
    }
    private static final class MouthCase extends Scenario {
        FreeRampDraft first,second,edited;RoadGraph.Node firstSocket;Map<UUID,RoadGraph.Segment> beforeDelete;
        MouthCase(GameTestHelper helper)throws ReflectiveOperationException{
            super(helper,"SRFreeRampSockets",8600,9100);
            actions.add(this::setup);actions.add(()->prepare(first));actions.add(this::commit);
            actions.add(()->firstSocket=owned(store,player.getUUID()).values().stream().filter(s->s.edge().alignment().equals(first.alignmentId()))
                    .flatMap(s->java.util.stream.Stream.of(s.start(),s.end())).filter(n->n.socket()!=null).findFirst().orElseThrow());
            actions.add(()->prepare(second));actions.add(this::commit);
            actions.add(()->{
                helper.assertTrue(store.graph.node(firstSocket.id()).position().distance(firstSocket.position())<1e-7,"building a nearby exit moved the existing entry socket");
                assertSockets(helper,store,player.getUUID());
                var parts=owned(store,player.getUUID()).values().stream().filter(s->s.edge().alignment().equals(first.alignmentId())).sorted(Comparator.comparingDouble(s->s.edge().paintPhase())).toList();
                var path=CircularRoute.ribbon(parts.stream().map(RoadGraph.Segment::curve).toList());
                var middle=path.station(path.length()/2).center().add(new Point3(.2,0,.2));
                edited=parts.get(0).edge().freeRamp().withWaypoints(List.of(new RampWaypoint(middle,ElevationMode.AUTO,1)));
            });
            actions.add(()->prepare(edited));actions.add(this::commit);actions.add(()->assertSockets(helper,store,player.getUUID()));
            actions.add(this::prepareRemoval);actions.add(this::commit);
            actions.add(()->{
                assertSockets(helper,store,player.getUUID());
                helper.assertTrue(owned(store,player.getUUID()).values().stream().noneMatch(s->s.edge().alignment().equals(first.alignmentId()))&&
                        owned(store,player.getUUID()).values().stream().anyMatch(s->s.edge().alignment().equals(second.alignmentId())),"removal lost the remaining adjacent ramp");
            });
            actions.add(()->history(true));actions.add(()->helper.assertTrue(owned(store,player.getUUID()).equals(beforeDelete),"one undo did not restore both nearby ramps and their host lane ordering"));
        }
        void setup(){
            var section=StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(p->p.id().equals("o6_green")).findFirst().orElseThrow();
            var rawHost=road(player.getUUID(),base.add(new Point3(0,10.4,0)),base.add(new Point3(500,10.4,0)),section);
            // This is an upper bridge. GROUND would ask the real planner for
            // ten metres of solid fill beneath the entire 500 m fixture.
            var host=new RoadGraph.Segment(rawHost.start(),rawHost.end(),rawHost.edge().withStructure(RoadGraph.Structure.ELEVATED));
            install(RoadJunctions.workSections(host,64),true);
            var lane=LaneTapers.lanes(section).stream().filter(l->l.flow()==CrossSection.Flow.FORWARD).reduce((a,b)->b).orElseThrow();
            var arrival=new TerminalSpec(TerminalKind.LANE_TAPER,host.edge().id(),host.edge().alignment(),300,lane.id(),1,TaperMode.AUXILIARY,32,14,base.add(new Point3(300,10.4,0)),null);
            first=new FreeRampDraft(UUID.randomUUID(),TerminalSpec.free(base.add(new Point3(150,0,150))),arrival,List.of(),profile(1,CrossSection.RoadClass.RAMP),RoadGraph.Structure.AUTO,5,true,false);
            second=new FreeRampDraft(UUID.randomUUID(),arrival.withStation(310),TerminalSpec.free(base.add(new Point3(460,20,150))),List.of(),profile(1,CrossSection.RoadClass.RAMP),RoadGraph.Structure.AUTO,5,true,false);
        }
        void prepareRemoval(){
            beforeDelete=owned(store,player.getUUID());
            var selected=beforeDelete.values().stream().filter(s->s.edge().alignment().equals(first.alignmentId())).toList();
            var removal=FreeRampPlanner.remove(store.graph,selected);hold(removal);
            var request=EditorNetwork.message("batchPrepare");request.putString("Op","delete");var rows=new ListTag();
            for(var road:selected){var row=new CompoundTag();row.putUUID("Id",road.edge().id());row.putLong("Version",store.graph.versionOf(road.edge().id()));rows.add(row);}
            request.put("Selected",rows);prepare(request,false);
        }
    }
    /** Exercise the new direction conversion through the same packets, full
     * collision/terrain validation and atomic world history used by the editor. */
    private static final class DirectionBorrowCase extends Scenario {
        final boolean arrival;UUID hostAlignment;FreeRampDraft draft,edited;
        Map<UUID,RoadGraph.Segment> original,created;
        DirectionBorrowCase(GameTestHelper helper,boolean arrival)throws ReflectiveOperationException{
            super(helper,arrival?"SRReverseBorrow":"SRWholeBorrow",arrival?11200:10100,arrival?12000:10500);
            this.arrival=arrival;
            actions.add(this::setup);actions.add(()->prepare(draft));actions.add(this::commit);
            actions.add(()->{
                verifyDirections();created=owned(store,player.getUUID());
                var authored=created.values().stream().filter(s->s.edge().alignment().equals(draft.alignmentId())).findFirst().orElseThrow().edge().freeRamp();
                helper.assertTrue(authored!=null,"direction conversion lost authored ramp data");
                for(var part:created.values())helper.assertTrue(GraphStorage.readSegment(GraphStorage.writeSegment(part)).equals(part),"direction conversion did not survive actual storage codec");
                if(arrival){
                    helper.assertTrue(authored.endTerminal().oppositeFlow(),"reverse arrival choice was not saved");
                    edited=authored.withEndTerminal(authored.endTerminal().withStation(192));
                }else edited=authored.withStartTerminal(authored.startTerminal().withStation(88));
            });
            actions.add(()->history(true));actions.add(()->helper.assertTrue(owned(store,player.getUUID()).equals(original),"one undo did not restore the original direction topology"));
            actions.add(()->history(false));actions.add(()->helper.assertTrue(owned(store,player.getUUID()).equals(created),"one redo did not restore converted mainline and ramp together"));
            actions.add(()->prepare(edited));actions.add(this::commit);actions.add(this::verifyDirections);
            actions.add(()->history(true));actions.add(()->helper.assertTrue(owned(store,player.getUUID()).equals(created),"undoing direction-conversion re-edit did not restore the prior geometry exactly"));
        }
        void setup(){
            CrossSection section;
            if(arrival)section=profile(2,CrossSection.RoadClass.HIGHWAY);
            else{
                var bands=new ArrayList<CrossSection.Band>();
                for(int i=1;i>=0;i--)bands.add(new CrossSection.Band("r"+i,CrossSection.Kind.MOTOR,CrossSection.Flow.REVERSE,4,0,"splineroads:road/asphalt"));
                bands.add(new CrossSection.Band("median",CrossSection.Kind.MEDIAN,CrossSection.Flow.NONE,1,0,"splineroads:road/asphalt"));
                for(int i=0;i<2;i++)bands.add(new CrossSection.Band("f"+i,CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4,0,"splineroads:road/asphalt"));
                section=new CrossSection("free_world_two_directions",1,bands,false,Map.of(),CrossSection.RoadClass.HIGHWAY);
            }
            var host=road(player.getUUID(),base,base.add(new Point3(320,0,0)),section);hostAlignment=host.edge().alignment();
            install(RoadJunctions.workSections(host,64),false);original=owned(store,player.getUUID());
            double station=arrival?200:80;
            var terminal=new TerminalSpec(TerminalKind.LANE_TAPER,host.edge().id(),hostAlignment,station,"f1",1,TaperMode.LANE_DROP,32,14,base.add(new Point3(station,0,0)),null).withOppositeFlow(arrival);
            var free=TerminalSpec.free(base.add(new Point3(arrival?310:270,0,arrival?-110:110)));
            draft=new FreeRampDraft(UUID.randomUUID(),arrival?free:terminal,arrival?terminal:free,List.of(),profile(2,CrossSection.RoadClass.RAMP),RoadGraph.Structure.GROUND,5,false,false);
        }
        void verifyDirections(){
            var roads=owned(store,player.getUUID()).values();
            var early=roads.stream().filter(s->s.edge().alignment().equals(hostAlignment)&&s.edge().paintPhase()<=32&&s.edge().paintPhase()+s.ribbon().length()>32).findFirst().orElseThrow();
            var late=roads.stream().filter(s->s.edge().alignment().equals(hostAlignment)&&s.edge().paintPhase()<=288&&s.edge().paintPhase()+s.ribbon().length()>288).findFirst().orElseThrow();
            int ef=activeFlow(early,32-early.edge().paintPhase(),CrossSection.Flow.FORWARD),er=activeFlow(early,32-early.edge().paintPhase(),CrossSection.Flow.REVERSE);
            int lf=activeFlow(late,288-late.edge().paintPhase(),CrossSection.Flow.FORWARD),lr=activeFlow(late,288-late.edge().paintPhase(),CrossSection.Flow.REVERSE);
            helper.assertTrue(ef==2&&er==2,"converted mainline upstream needs two real lanes in each direction: "+ef+"/"+er);
            helper.assertTrue(arrival?lf==2&&lr==0:lf==0&&lr==2,"wrong real downstream direction counts after borrow conversion: "+lf+"/"+lr);
            assertSockets(helper,store,player.getUUID());
        }
    }
    private static int activeFlow(RoadGraph.Segment road,double at,CrossSection.Flow flow){
        var row=road.ribbon().station(at);int count=0;
        for(var lane:LaneTapers.lanes(road.edge().profile()))if(lane.flow()==flow&&row.at(lane.center()-lane.width()/2).distance(row.at(lane.center()+lane.width()/2))>.1)count++;
        return count;
    }
    private static void assertSockets(GameTestHelper helper,GraphStorage store,UUID owner){
        var roads=owned(store,owner).values();var checked=new HashSet<UUID>();
        for(var road:roads)for(var node:List.of(road.start(),road.end()))if(node.socket()!=null&&checked.add(node.id()))
            helper.assertTrue(roads.stream().anyMatch(host->LaneJunctions.sitsOnLane(node,host)),"final committed socket is detached: "+node.position());
    }
    private static String status(CompoundTag reply){
        if(reply==null)return "no response";
        return "text="+reply.getString("Text")+", error="+reply.getBoolean("Error")+", queued="+reply.getBoolean("Queued")
                +", phase="+reply.getString("Phase")+", freeRamp="+reply.getBoolean("FreeRamp")+", batch="+reply.hasUUID("BatchToken")
                +", job="+(reply.hasUUID("JobId")?reply.getUUID("JobId"):"none")+", reason="+reply.getString("QueueReason")
                +", count="+reply.getInt("Count")+", mspt="+reply.getDouble("Mspt");
    }
    private static String jobStatus(ConstructionJobs.Job job){
        return job==null?"no job":"phase="+job.phase+", paused="+job.paused+", message="+job.message+", applied="+job.applied
                +", transactions="+job.steps.size()+", sections="+job.sections.size()+", loaded="+job.held.size()
                +"/"+(job.needed==null?0:job.needed.size())+", sectionLimit="+job.editSectionLength;
    }
    private static final class BackgroundCase {
        final GameTestHelper helper;final net.minecraft.server.level.ServerLevel level;final GraphStorage store;
        final ServerPlayer player;final Client client=new Client();final ServerGamePacketListenerImpl prior;
        final Map<UUID,ServerPlayer> registeredPlayers;final ServerPlayer priorRegistered;
        final Point3 base;ConstructionJobs.Job job;Map<UUID,RoadGraph.Segment> original,created;Map<UUID,List<TerrainEdits.Delta>> terrainBefore;
        final Set<Long> reviewTickets=new HashSet<>();final long began=System.nanoTime();
        Map<Long,Long> reviewTerrain;BakedRoadDecks.Prepared reviewedBaked;
        int stage;long revision;boolean finished;
        @SuppressWarnings("unchecked")
        BackgroundCase(GameTestHelper helper)throws ReflectiveOperationException{
            this.helper=helper;level=helper.getLevel();store=GraphStorage.in(level);
            var origin=helper.absolutePos(BlockPos.ZERO).offset(6400,0,6600);base=new Point3(origin.getX(),level.getMinBuildHeight()+4.25,origin.getZ());
            player=FakePlayerFactory.get(level,new GameProfile(UUID.randomUUID(),"SRFreeRampCold"));player.setGameMode(GameType.CREATIVE);player.moveTo(base.x()+60,base.y()+2,base.z()+20);
            // The real level tick checks online ownership before advancing background jobs.
            var field=net.minecraft.server.players.PlayerList.class.getDeclaredField("playersByUUID");field.setAccessible(true);
            registeredPlayers=(Map<UUID,ServerPlayer>)field.get(level.getServer().getPlayerList());
            priorRegistered=registeredPlayers.put(player.getUUID(),player);
            prior=player.connection;player.connection=new ServerGamePacketListenerImpl(level.getServer(),client,player);
        }
        void begin(){
            var host=road(player.getUUID(),base,base.add(new Point3(120,0,0)),profile(3,CrossSection.RoadClass.HIGHWAY));load(level,List.of(host));
            var initial=new EditHistory.Change(UUID.randomUUID(),List.of(),List.of(host));var geometry=EditorServer.validateChange(player,store,initial);
            initial=TerrainEdits.prepare(player,store,initial,geometry);EditorServer.applyChange(player,store,store.graph.revision(),initial,geometry);EditorServer.checkpoint(player,initial);
            original=owned(store,player.getUUID());terrainBefore=new HashMap<>(store.terrain);revision=store.graph.revision();
            var terminal=new TerminalSpec(TerminalKind.LANE_TAPER,host.edge().id(),host.edge().alignment(),60,"f2",1,TaperMode.AUXILIARY,32,14,base.add(new Point3(60,0,4)),null);
            var draft=new FreeRampDraft(UUID.randomUUID(),terminal,TerminalSpec.free(base.add(new Point3(480,0,150))),
                    List.of(new RampWaypoint(base.add(new Point3(260,0,110)),ElevationMode.LOCKED_Y,1)),profile(1,CrossSection.RoadClass.RAMP),RoadGraph.Structure.GROUND,5,false,false);
            var cold=FreeRampPlanner.plan(store.graph,player.getUUID(),draft).after().stream().map(SpatialRoads.Geometry::of).anyMatch(g->store.workload.missing(level,g));
            helper.assertTrue(cold,"background test must begin with unloaded route chunks");
            var request=EditorNetwork.message("batchPrepare");request.putString("Op","freeRamp");request.putUUID("DraftId",UUID.randomUUID());request.putBoolean("ManualQueue",true);request.put("FreeRampDraft",FreeRampCodec.write(draft));
            var rows=new ListTag();var row=new CompoundTag();row.putUUID("Id",host.edge().id());row.putLong("Version",store.graph.versionOf(host.edge().id()));rows.add(row);request.put("HostVersions",rows);
            var reply=client.ask(player,request);
            helper.assertTrue(reply.getBoolean("Queued")&&reply.getBoolean("FreeRamp")&&reply.hasUUID("JobId")&&reply.getString("Phase").equals("PLAN")&&!reply.getBoolean("StartRequested"),"background preparation must remain an uncommitted ramp preview");
            var query=jobCommand(reply.getUUID("JobId"),"list");job=store.jobs.command(player,store,query,new CompoundTag());
            helper.onEachTick(this::tick);
        }
        void tick(){
            if(finished)return;
            try{
                helper.assertTrue(System.nanoTime()-began<120_000_000_000L,"cold ramp scenario exceeded 120 seconds");
                if(job.needed!=null){int loaded=0;for(long key:job.needed)if(level.getChunkSource().getChunkNow(ChunkPos.getX(key),ChunkPos.getZ(key))==null){level.getChunk(ChunkPos.getX(key),ChunkPos.getZ(key));if(++loaded==8)break;}}
                holdAvailablePlanningChunks();
                if(stage==1&&job.phase==ConstructionJobs.Phase.BUILD){
                    helper.assertTrue(ContinuousCollision.current(level,reviewTerrain),"cache-reuse fixture changed a reviewed chunk lifecycle before build");
                    reviewedBaked.verify(player,store,job.steps.get(0));
                }
                ConstructionJobs.advance(level,store,player,job);
                holdAvailablePlanningChunks();
                if(stage==0&&job.phase==ConstructionJobs.Phase.REVIEW&&reviewTerrain==null)holdReviewedChunks();
                TerrainJournal.finishQueued(level);
                helper.assertTrue(!job.paused,"background free-ramp operation paused: "+job.message);
                if(stage==0){
                    helper.assertTrue(store.graph.revision()==revision&&owned(store,player.getUUID()).equals(original),"background planning mutated live topology before confirmation");
                    if(job.phase!=ConstructionJobs.Phase.REVIEW)return;
                    var preview=client.ask(player,jobCommand(job.id,"list"));
                    helper.assertTrue(preview.getBoolean("FreeRamp")&&!preview.getList("PreviewSegments",Tag.TAG_COMPOUND).isEmpty()&&!preview.getList("LanePreviewRoads",Tag.TAG_COMPOUND).isEmpty(),"background review omitted the complete ramp/mainline preview");
                    helper.assertTrue(job.steps.size()==1&&job.steps.get(0).after().size()>3,"background work pieces must remain one atomic graph transaction");
                    client.ask(player,jobCommand(job.id,"build"));stage=1;
                }else if(stage==1&&job.phase==ConstructionJobs.Phase.DONE){
                    created=owned(store,player.getUUID());helper.assertTrue(store.graph.revision()==revision+1&&job.applied==1,"one confirmation must commit all ramp work pieces in one graph revision");
                    helper.assertTrue(job.validationReuses==1,"unchanged graph/terrain repeated the completed exact validation during build");
                    helper.assertTrue(job.bakedReuses==1,"unchanged raw world repeated its reviewed native-deck preparation during build");
                    System.out.println("COLD_RAMP_CACHE_REUSE chunks="+reviewTerrain.size()+" observations="+reviewedBaked.observed().size()+" validationReuses="+job.validationReuses+" bakedReuses="+job.bakedReuses+" firstBuildAtomic=true");
                    helper.assertTrue(created.values().stream().anyMatch(s->s.edge().freeRamp()!=null),"background build omitted saved ramp authoring data");
                    var done=client.ask(player,jobCommand(job.id,"list"));helper.assertTrue(done.getString("Phase").equals("DONE")&&done.getBoolean("FreeRamp"),"background completion was not reported to the active ramp tool");
                    client.ask(player,EditorNetwork.message("undo"));stage=2;
                }else if(stage==2&&job.phase==ConstructionJobs.Phase.CANCELLED){
                    helper.assertTrue(owned(store,player.getUUID()).equals(original)&&store.terrain.equals(terrainBefore),"one undo did not restore the original unsplit host and terrain ownership");
                    client.ask(player,EditorNetwork.message("redo"));stage=3;
                }else if(stage==3&&job.phase==ConstructionJobs.Phase.DONE){
                    helper.assertTrue(owned(store,player.getUUID()).equals(created),"one redo did not restore the exact background transaction");
                    release();helper.succeed();
                }
            }catch(Throwable error){
                try{release();}catch(Throwable cleanup){error.addSuppressed(cleanup);}
                error.printStackTrace();helper.fail(error+"; "+jobStatus(job));
            }
        }
        @SuppressWarnings("unchecked")
        void holdAvailablePlanningChunks()throws ReflectiveOperationException{
            var chunks=new HashSet<Long>();if(job.needed!=null)chunks.addAll(job.needed);
            if(job.bakedPlan!=null){
                var field=BakedRoadDecks.Preparation.class.getDeclaredField("terrainSnapshot");field.setAccessible(true);
                chunks.addAll(((Map<Long,Long>)field.get(job.bakedPlan)).keySet());
            }
            for(long key:chunks)if(level.getChunkSource().getChunkNow(ChunkPos.getX(key),ChunkPos.getZ(key))!=null&&reviewTickets.add(key))
                level.getChunkSource().addRegionTicket(FIXTURE_TICKET,new ChunkPos(key),0,player.getUUID());
        }
        @SuppressWarnings("unchecked")
        void holdReviewedChunks()throws ReflectiveOperationException{
            // A FakePlayer registered only in playersByUUID does not retain its
            // viewing chunks. PLAN releases construction tickets at REVIEW;
            // hold the exact reviewed domain so this scenario tests the cache-
            // reuse branch, while its initial route remains genuinely cold.
            Object snapshot=job.terrainSnapshots.get(job.steps.get(0).id());
            helper.assertTrue(snapshot!=null,"completed cold preview did not retain its exact preparation");
            var chunks=snapshot.getClass().getDeclaredMethod("chunks");chunks.setAccessible(true);
            var baked=snapshot.getClass().getDeclaredMethod("baked");baked.setAccessible(true);
            reviewTerrain=Map.copyOf((Map<Long,Long>)chunks.invoke(snapshot));reviewedBaked=(BakedRoadDecks.Prepared)baked.invoke(snapshot);
            helper.assertTrue(reviewedBaked!=null,"completed cold preview omitted its native-deck preparation");
            for(long key:reviewTerrain.keySet()){
                helper.assertTrue(level.getChunkSource().getChunkNow(ChunkPos.getX(key),ChunkPos.getZ(key))!=null,"review cache includes an unavailable chunk");
                if(reviewTickets.add(key))level.getChunkSource().addRegionTicket(FIXTURE_TICKET,new ChunkPos(key),0,player.getUUID());
            }
            helper.assertTrue(ContinuousCollision.current(level,reviewTerrain),"reviewed chunks already changed before the cache-reuse fixture retained them");
            reviewedBaked.verify(player,store,job.steps.get(0));
            System.out.println("COLD_RAMP_CACHE_REVIEW chunks="+reviewTerrain.size()+" rawGuard=true lifecycleGuard=true fakePlayerTickets="+reviewTickets.size());
        }
        void release(){
            if(finished)return;finished=true;player.connection=prior;
            for(long key:reviewTickets)level.getChunkSource().removeRegionTicket(FIXTURE_TICKET,new ChunkPos(key),0,player.getUUID());reviewTickets.clear();
            if(priorRegistered==null)registeredPlayers.remove(player.getUUID());else registeredPlayers.put(player.getUUID(),priorRegistered);
        }
    }
    private static CompoundTag jobCommand(UUID id,String operation){
        var request=EditorNetwork.message("draftJob");request.putUUID("JobId",id);request.putString("Op",operation);request.putBoolean("FreeRampPreview",true);return request;
    }
    private static Map<UUID,RoadGraph.Segment> owned(GraphStorage store,UUID owner){
        var result=new HashMap<UUID,RoadGraph.Segment>();for(var edge:store.graph.edges())if(edge.owner().equals(owner))result.put(edge.id(),store.graph.segment(edge.id()));return result;
    }
    private static void load(net.minecraft.server.level.ServerLevel level,Collection<RoadGraph.Segment> roads){
        for(var road:roads)for(long key:SpatialRoads.Geometry.of(road).chunks())for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++)level.getChunk(ChunkPos.getX(key)+dx,ChunkPos.getZ(key)+dz);
    }
    private static CrossSection profile(int lanes,CrossSection.RoadClass kind){
        var bands=new ArrayList<CrossSection.Band>();
        for(int i=0;i<lanes;i++)bands.add(new CrossSection.Band("f"+i,CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4,0,"splineroads:road/asphalt"));
        return new CrossSection("free_world_"+kind+lanes,1,bands,false,Map.of(),kind);
    }
    private static RoadGraph.Segment road(UUID owner,Point3 a,Point3 b,CrossSection profile){
        var x=new RoadGraph.Node(UUID.randomUUID(),a);var y=new RoadGraph.Node(UUID.randomUUID(),b);var c=RoadCurve.line(a,b);
        return new RoadGraph.Segment(x,y,new RoadGraph.Edge(UUID.randomUUID(),owner,x.id(),y.id(),c.out(),c.in(),profile,5,RoadGraph.Structure.GROUND));
    }
    private FreeRampWorldTests(){}
}
