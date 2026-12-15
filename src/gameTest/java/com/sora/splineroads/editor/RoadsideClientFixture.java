package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/** Native-client visual fixture installed through the real world construction path. */
public final class RoadsideClientFixture {
    private static final TicketType<UUID> TICKET=TicketType.create("sr_roadside_client_fixture",UUID::compareTo);
    private static CrossSection profile(String id){return StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(p->p.id().equals(id)).findFirst().orElseThrow();}
    /** The supplied origin is a ground-level reference. Returned focus points
     * are actual built locations, suitable for the editor's locate/focus action. */
    public static Map<String,Point3> install(ServerPlayer player,Point3 origin){
        var store=GraphStorage.in(player.serverLevel());var base=origin.add(new Point3(0,12,0));
        var bridgeProfile=profile("o4_rail").withBridge(new BridgeDesign.Settings(BridgeDesign.Type.SUSPENSION,256,12,0));
        var bridge=road(player,base,base.add(new Point3(120,0,0)),bridgeProfile);
        var bridgePlan=BridgeDesign.prepare(List.of(bridge));
        var bridgeWork=ConstructionJobs.editWorkSections(new EditHistory.Change(UUID.randomUUID(),List.of(),bridgePlan),32);
        var builtBridge=commit(player,store,List.of(),bridgeWork.after());
        int bridgeLights=builtBridge.stream().mapToInt(r->r.edge().streetLights().size()).sum();
        if(bridgeLights<8)throw new IllegalStateException("Native graded suspension bridge omitted approach lights: "+bridgeLights);
        var ordinary=curve(player,base.add(new Point3(180,0,0)),24,profile("o4_rail"));
        var highway=curve(player,base.add(new Point3(245,0,0)),70,profile("h4_rail"));
        var gentle=curve(player,base.add(new Point3(180,0,150)),150,profile("o4_rail"));
        commit(player,store,List.of(),List.of(ordinary,highway,gentle));
        if(!CurveGuidance.paint(gentle,gentle.ribbon()).isEmpty()||store.spatial.fixtures(gentle.edge().id()).stream()
                .filter(p->p.surface()==RoadFixtures.Surface.SIGN_BOARD&&p.color()==0xff19477e).count()<4)
            throw new IllegalStateException("Native gentle curve must have direction boards without speed-reduction paint");
        var start=base.add(new Point3(420,0,0));
        var host=road(player,start,start.add(new Point3(240,0,0)),profile("h3_one"));
        host=commit(player,store,List.of(),List.of(host)).get(0);
        var lanes=LaneTapers.lanes(host.edge().profile());var lane=lanes.get(lanes.size()-1);
        var terminal=new TerminalSpec(TerminalKind.LANE_TAPER,host.edge().id(),host.edge().alignment(),65,lane.id(),1,
                TaperMode.AUXILIARY,32,14,host.ribbon().station(65).at(lane.center()),null);
        var draft=new FreeRampDraft(UUID.randomUUID(),terminal,TerminalSpec.free(start.add(new Point3(185,0,65))),
                List.of(new RampWaypoint(start.add(new Point3(138,0,36)),ElevationMode.LOCKED_Y,1)),profile("r1"),RoadGraph.Structure.ELEVATED,5,false,false);
        var plan=FreeRampPlanner.plan(store.graph,player.getUUID(),draft);
        var installed=commit(player,store,plan.before(),plan.after());
        var signId=InterchangeSigns.freeRampSignId(draft.alignmentId());
        var owner=installed.stream().filter(r->r.edge().gantries().stream().anyMatch(g->g.id().equals(signId))).findFirst()
                .orElseThrow(()->new IllegalStateException("Native exit fixture has no existing large FORK sign"));
        var sign=owner.edge().gantries().stream().filter(g->g.id().equals(signId)).findFirst().orElseThrow();
        if(sign.kind()!=Gantries.Kind.FORK||store.spatial.fixtures(owner.edge().id()).stream()
                .noneMatch(p->p.surface()==RoadFixtures.Surface.SIGN_BOARD&&p.color()==0xff1c8a36))
            throw new IllegalStateException("Native exit fixture has no visible existing large green FORK board");
        var gore=new RampGore.Layout(installed);
        if(installed.stream().flatMap(r->gore.parts(r.edge().id()).stream())
                .anyMatch(p->p.surface()==RoadFixtures.Surface.SIGN_BOARD&&p.color()==0xff19477e))
            throw new IllegalStateException("Native exit fixture still has the unwanted compact blue marker");
        var focus=new LinkedHashMap<String,Point3>();
        focus.put("bridge-lights",base.add(new Point3(60,12,0)));
        focus.put("curve-guidance",base.add(new Point3(238,0,22)));
        focus.put("gentle-curve-guidance",gentle.ribbon().station(gentle.ribbon().length()/2).center());
        focus.put("exit-sign",sign.anchor().add(new Point3(0,sign.clearance()+1.5,0)));
        var highwayPath=store.graph.segment(highway.edge().id()).ribbon();
        var chevron=store.spatial.fixtures(highway.edge().id()).stream()
                .filter(p->p.surface()==RoadFixtures.Surface.SIGN_BOARD&&p.color()==0xff19477e)
                .filter(p->{var centre=p.a().mix(p.b(),.5);var row=highwayPath.station(Gantries.project(highwayPath,centre));var delta=centre.sub(row.center());return delta.x()*row.rightX()+delta.z()*row.rightZ()>0;})
                .min(Comparator.comparingDouble(p->Math.abs(Gantries.project(highwayPath,p.a().mix(p.b(),.5))-24))).orElseThrow();
        var chevronCentre=chevron.a().mix(chevron.b(),.5).add(new Point3(0,chevron.height()/2,0));
        focus.put("curve-chevron-front",chevronCentre);
        focus.put("curve-chevron-back",chevronCentre);
        focus.put("remote-light",highwayPath.station(highwayPath.length()-4).center().add(new Point3(0,.5,0)));
        return Collections.unmodifiableMap(focus);
    }
    public record ExitSite(UUID host,FreeRampDraft draft,Point3 focus){}
    /** Representative narrow parallel split matching the screenshot configuration; only the mainline is installed so
     * the actual editor still previews and commits the ramp. */
    public static ExitSite installNarrowExitMainline(ServerPlayer player,Point3 origin){
        var store=GraphStorage.in(player.serverLevel());var base=origin.add(new Point3(0,12,0));
        var host=road(player,base,base.add(new Point3(600,0,0)),profile("o4_rail"));
        host=commit(player,store,List.of(),List.of(host)).get(0);
        var lanes=LaneTapers.lanes(host.edge().profile());var lane=lanes.get(lanes.size()-1);
        var socket=new TerminalSpec(TerminalKind.LANE_TAPER,host.edge().id(),host.edge().alignment(),100,lane.id(),1,
                TaperMode.AUXILIARY,32,14,host.ribbon().station(100).at(lane.center()),null);
        var draft=new FreeRampDraft(UUID.randomUUID(),socket,TerminalSpec.free(base.add(new Point3(500,0,12))),
                List.of(new RampWaypoint(base.add(new Point3(260,0,12)),ElevationMode.LOCKED_Y,1)),
                profile("r1"),RoadGraph.Structure.ELEVATED,5,false,false);
        return new ExitSite(host.edge().id(),draft,base.add(new Point3(210,0,10)));
    }
    public record ExitBuilt(Gantries.Gantry sign,UUID owner,int boardParts,int supportCorners,int compactMarkers){}
    public static ExitBuilt inspectNarrowExit(ServerPlayer player,UUID alignment){
        var store=GraphStorage.in(player.serverLevel());var id=InterchangeSigns.freeRampSignId(alignment);
        var roads=store.graph.edges().stream().map(e->store.graph.segment(e.id())).toList();
        var owners=roads.stream().filter(r->r.edge().gantries().stream().anyMatch(g->g.id().equals(id))).toList();
        if(owners.isEmpty())return null;
        if(owners.size()!=1)throw new IllegalStateException("Large exit sign was duplicated across installed road pieces");
        var owner=owners.get(0);var sign=owner.edge().gantries().stream().filter(g->g.id().equals(id)).findFirst().orElseThrow();
        var frame=Gantries.frameParts(sign,owner.ribbon(),owner.edge().profile(),false);
        if(sign.kind()!=Gantries.Kind.FORK||!store.spatial.fixtures(owner.edge().id()).containsAll(frame))
            throw new IllegalStateException("Installed large FORK frame is incomplete");
        int boards=(int)frame.stream().filter(p->p.surface()==RoadFixtures.Surface.SIGN_BOARD&&p.color()==0xff1c8a36&&p.height()>3).count();
        if(boards!=1)throw new IllegalStateException("Expected one existing large green exit board, found "+boards);
        int supported=0;
        for(int x:new int[]{-1,1})for(int z:new int[]{-1,1}){
            double rx=sign.post().rightX(),rz=sign.post().rightZ();
            var corner=sign.anchor().add(new Point3((rx*x+rz*z)*.195,0,(rz*x-rx*z)*.195));double top=SignPavement.height(sign,corner);
            var area=new net.minecraft.world.phys.AABB(corner.x()-.003,top-.12,corner.z()-.003,corner.x()+.003,top-.01,corner.z()+.003);
            if(store.spatial.collisionShapes(player.serverLevel(),area).isEmpty())throw new IllegalStateException("No native collision supports a large-sign mast corner");
            supported++;
        }
        var gore=new RampGore.Layout(roads);int markers=(int)roads.stream().flatMap(r->gore.parts(r.edge().id()).stream())
                .filter(p->p.surface()==RoadFixtures.Surface.SIGN_BOARD&&p.color()==0xff19477e).count();
        if(markers!=0)throw new IllegalStateException("Unexpected compact blue nose sign survived construction");
        return new ExitBuilt(sign,owner.edge().id(),boards,supported,markers);
    }
    public record LightSample(BlockPos at,int sky,boolean loaded,boolean lightCorrect,String block,String above){}
    public record LightProbe(LightSample target,List<LightSample> road,boolean lightWork,boolean normalWatch,boolean cameraWatch,long tick){
        public LightProbe{road=List.copyOf(road);}
    }
    public record LightCanopy(Map<BlockPos,BlockState> previous){
        public LightCanopy{previous=Map.copyOf(previous);}
    }
    private static LightSample lightSample(ServerLevel level,BlockPos at){
        var chunk=level.getChunkSource().getChunkNow(at.getX()>>4,at.getZ()>>4);
        return new LightSample(at.immutable(),chunk==null?-1:level.getBrightness(LightLayer.SKY,at),chunk!=null,
                chunk!=null&&chunk.isLightCorrect(),chunk==null?"unloaded":chunk.getBlockState(at).toString(),
                chunk==null?"unloaded":chunk.getBlockState(at.above()).toString());
    }
    /** Called only through server.submit: observe the actual vanilla light
     * provider, including whether the body or only the editor camera subscribes. */
    public static LightProbe probeLight(ServerPlayer player,BlockPos target,List<BlockPos> points){
        var level=player.serverLevel();var pos=new ChunkPos(target);
        return new LightProbe(lightSample(level,target),points.stream().map(p->lightSample(level,p)).toList(),
                level.getLightEngine().hasLightWork(),level.getChunkSource().chunkMap.getPlayers(pos,false).contains(player),
                EditorChunkView.watches(player.getUUID(),pos.toLong()),level.getGameTime());
    }
    /** A real opaque roof changes skylight through vanilla's asynchronous
     * engine. Its small footprint is enough to require a strict light decrease. */
    public static LightCanopy coverLight(ServerPlayer player,BlockPos target){
        var level=player.serverLevel();var previous=new LinkedHashMap<BlockPos,BlockState>();
        for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++){
            var at=target.offset(x,4,z);var state=level.getBlockState(at);
            if(!state.isAir())throw new IllegalStateException("Remote-light roof would replace an existing block at "+at+": "+state);
            previous.put(at,state);
        }
        var canopy=new LightCanopy(previous);
        try{
            for(var at:previous.keySet())if(!level.setBlock(at,Blocks.STONE.defaultBlockState(),Block.UPDATE_ALL))
                throw new IllegalStateException("Could not install the remote-light roof at "+at);
        }catch(RuntimeException failed){uncoverLight(level,canopy);throw failed;}
        return canopy;
    }
    public static void uncoverLight(ServerLevel level,LightCanopy canopy){
        for(var entry:canopy.previous().entrySet())level.setBlock(entry.getKey(),entry.getValue(),Block.UPDATE_ALL);
    }
    private static RoadGraph.Segment road(ServerPlayer player,Point3 a,Point3 b,CrossSection profile){
        var c=RoadCurve.line(a,b);return road(player,c,profile);
    }
    private static RoadGraph.Segment curve(ServerPlayer player,Point3 start,double radius,CrossSection profile){
        double handle=radius*4*Math.tan(Math.PI/8)/3;
        return road(player,new RoadCurve(start,start.add(new Point3(handle,0,0)),start.add(new Point3(radius,0,radius-handle)),start.add(new Point3(radius,0,radius))),profile);
    }
    private static RoadGraph.Segment road(ServerPlayer player,RoadCurve c,CrossSection profile){
        var a=new RoadGraph.Node(UUID.randomUUID(),c.start());var b=new RoadGraph.Node(UUID.randomUUID(),c.end());
        return new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),player.getUUID(),a.id(),b.id(),c.out(),c.in(),profile,5,RoadGraph.Structure.ELEVATED));
    }
    private static List<RoadGraph.Segment> commit(ServerPlayer player,GraphStorage store,List<RoadGraph.Segment> before,List<RoadGraph.Segment> after){
        var level=player.serverLevel();var chunks=new HashSet<Long>();
        try{
            for(var road:after)for(long key:Footprint.cells(road.ribbon(),road.edge().profile().width()+24,65536).stream().map(cell->ChunkPos.asLong(cell.x()>>4,cell.z()>>4)).distinct().toList())for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++){
                long position=ChunkPos.asLong(ChunkPos.getX(key)+dx,ChunkPos.getZ(key)+dz);
                if(chunks.add(position)){var at=new ChunkPos(position);level.getChunkSource().addRegionTicket(TICKET,at,0,player.getUUID());level.getChunk(at.x,at.z);}
            }
            var change=new EditHistory.Change(UUID.randomUUID(),before,after);
            change=EditorServer.planStructures(level,store,change,Map.of(),level::getBlockState,after);
            var geometry=EditorServer.validateChange(player,store,change);
            change=TerrainEdits.prepare(player,store,change,geometry);
            EditorServer.applyChange(player,store,store.graph.revision(),change,geometry);
            EditorServer.checkpoint(player,change);TerrainJournal.finishQueued(level);
            return change.after().stream().map(r->store.graph.segment(r.edge().id())).toList();
        }finally{
            for(long key:chunks)level.getChunkSource().removeRegionTicket(TICKET,new ChunkPos(key),0,player.getUUID());
        }
    }
    private RoadsideClientFixture(){}
}
