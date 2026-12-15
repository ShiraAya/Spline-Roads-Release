package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.*;
import net.minecraft.world.level.GameType;
import net.minecraftforge.gametest.*;
import net.minecraftforge.common.util.FakePlayerFactory;
import com.mojang.authlib.GameProfile;

@GameTestHolder("splineroads")
@PrefixGameTestTemplate(false)
public final class InterchangeWorldTests {
    private static GraphStorage empty(){
        var tag=new CompoundTag();tag.putInt("Schema",1);return GraphStorage.read(tag);
    }
    @GameTest(template="flat_plot",timeoutTicks=100)
    public static void existingInterchangeUsesSelectedElevationAndEndpointPolicy(GameTestHelper h){
        var player=FakePlayerFactory.get(h.getLevel(),new GameProfile(UUID.randomUUID(),"SRHeightFit"));
        var store=empty();var selected=new ListTag();
        double upper=66.193761467889;
        var roads=List.of(JunctionWorldTests.street(player.getUUID(),189.4464,upper,95.2401,295.5510,upper,95.9196),
                JunctionWorldTests.street(player.getUUID(),243.7514,56,184.7169,241.4782,56,41.3367));
        for(var road:roads){
            store.graph.insert(store.graph.revision(),road);store.spatial.install(road);
            var row=new CompoundTag();row.putUUID("Id",road.edge().id());row.putLong("Version",store.graph.versionOf(road.edge().id()));selected.add(row);
        }
        for(boolean adjust:List.of(false,true))for(boolean lower:List.of(false,true)){
            var input=new CompoundTag();input.putString("Op","interchange");input.putString("Style","CLOVERLEAF");input.put("Selected",selected);
            input.putBoolean("AdjustEndpoints",adjust);input.putBoolean("AllowLowering",lower);
            EditHistory.Change change;
            try{change=EditorServer.changes(player,store,input);}
            catch(IllegalArgumentException error){
                h.assertTrue(!adjust&&error.getMessage().contains("端点固定"),"意外的立交错误 "+error.getMessage());continue;
            }
            h.assertTrue(adjust,"关闭调整时移动了短路臂的既有端点");
            var center=GraphStorage.point(input.getCompound("DesignCenter"));
            for(var host:roads){
                boolean upperRoad=host.equals(roads.get(0));
                var near=change.after().stream().filter(r->r.edge().interchange()!=null&&!r.edge().profile().roadClass().connector())
                    .filter(r->(Math.abs(r.curve().tangent(.5).x())>.7)==upperRoad)
                    .min(Comparator.comparingDouble(r->r.ribbon().station(Gantries.project(r.ribbon(),center)).center().distance(center))).orElseThrow();
                var ribbon=near.ribbon();double y=ribbon.station(Gantries.project(ribbon,center)).center().y();
                double expected=upperRoad?(lower?63:upper):56;
                h.assertTrue(Math.abs(y-expected)<.03,"主线层序或标高错误：实际 "+y+"，预期 "+expected);
            }
        }
        h.succeed();
    }
    public static List<UUID> streetDetailScene(net.minecraft.server.level.ServerPlayer player,Point3 center){
        var store=GraphStorage.in(player.serverLevel());
        var profile=StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(s->s.id().equals("o6_green")).findFirst().orElseThrow();
        var hub=new RoadGraph.Node(UUID.randomUUID(),center);var roads=new ArrayList<RoadGraph.Segment>();
        for(int[] d:new int[][]{{60,0},{0,60},{-60,0},{0,-60}}){
            var end=new RoadGraph.Node(UUID.randomUUID(),center.add(new Point3(d[0],0,d[1])));
            var curve=RoadCurve.line(center,end.position());
            var junctionProfile=Boolean.getBoolean("sr.feedback4Shader")?StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(s->s.id().equals("o6_green_walk")).findFirst().orElseThrow().withRoadName(List.of("滨江路|BINJIANG LU","南大街|NAN DAJIE","中山路|ZHONGSHAN LU","北大街|BEI DAJIE").get(roads.size())):profile;
            roads.add(new RoadGraph.Segment(hub,end,new RoadGraph.Edge(UUID.randomUUID(),player.getUUID(),hub.id(),end.id(),curve.out(),curve.in(),junctionProfile,5)));
        }
        var from=center.add(new Point3(-80,0,110));var to=center.add(new Point3(80,0,110));
        var longRoad=JunctionWorldTests.street(player.getUUID(),from.x(),from.y(),from.z(),to.x(),to.y(),to.z());
        var bands=new ArrayList<CrossSection.Band>();
        bands.add(StandardSections.band("lwalk",CrossSection.Kind.WALK,CrossSection.Flow.NONE,4));
        bands.add(StandardSections.band("lbus",CrossSection.Kind.BUS,CrossSection.Flow.REVERSE,4));
        bands.addAll(profile.bands());
        bands.add(StandardSections.band("rbus",CrossSection.Kind.BUS,CrossSection.Flow.FORWARD,4));
        bands.add(StandardSections.band("rwalk",CrossSection.Kind.WALK,CrossSection.Flow.NONE,4));
        var e=longRoad.edge();var section=new CrossSection("detail_boulevard",1,bands).withLighting(StreetLights.Config.DEFAULT);
        longRoad=new RoadGraph.Segment(longRoad.start(),longRoad.end(),new RoadGraph.Edge(e.id(),e.owner(),e.start(),e.end(),e.out(),e.in(),section,5));
        roads.addAll(RoadJunctions.workSections(longRoad,40));
        var geometry=roads.stream().map(SpatialRoads.Geometry::of).toList();
        for(var g:geometry)for(var k:g.chunks())player.serverLevel().getChunk(net.minecraft.world.level.ChunkPos.getX(k),net.minecraft.world.level.ChunkPos.getZ(k));
        player.serverLevel().setDayTime(6000);
        var pos=new net.minecraft.core.BlockPos.MutableBlockPos();
        for(int x=(int)Math.floor(from.x());x<=Math.floor(to.x());x++)for(int z=(int)Math.floor(from.z()-28);z<=Math.floor(from.z()+28);z++)
            player.serverLevel().setBlock(pos.set(x,(int)Math.floor(from.y())-1,z),net.minecraft.world.level.block.Blocks.SAND.defaultBlockState(),2);
        var fitted=EditorServer.planStructures(player.serverLevel(),store,new EditHistory.Change(UUID.randomUUID(),List.of(),roads));
        geometry=fitted.after().stream().map(SpatialRoads.Geometry::of).toList();
        var change=TerrainEdits.prepare(player,store,fitted,geometry);
        EditorServer.applyChange(player,store,store.graph.revision(),change,geometry);EditorServer.checkpoint(player,change);
        if(Boolean.getBoolean("sr.furnitureSmoke"))StationSignalTests.enableSmokeLights(player,store.spatial.hub(hub.id()));
        return roads.stream().map(r->r.edge().id()).toList();
    }
    public static void fourthTurnScene(net.minecraft.server.level.ServerPlayer player,Point3 center){
        var level=player.serverLevel();var store=GraphStorage.in(level);var n=new RoadGraph.Node(UUID.randomUUID(),center);
        var profile=StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(s->s.id().equals("o6_green")).findFirst().orElseThrow();
        var roads=new ArrayList<RoadGraph.Segment>();
        for(int[] d:new int[][]{{108,0},{-108,0},{0,108}}){
            var end=new RoadGraph.Node(UUID.randomUUID(),center.add(new Point3(d[0],0,d[1])));var c=RoadCurve.line(center,end.position());
            roads.add(new RoadGraph.Segment(n,end,new RoadGraph.Edge(UUID.randomUUID(),player.getUUID(),n.id(),end.id(),c.out(),c.in(),profile,5)));
        }
        var hub=RoadJunctions.hub(n,roads);
        for(var road:roads)for(long k:SpatialRoads.Geometry.of(road).chunks())level.getChunk(net.minecraft.world.level.ChunkPos.getX(k),net.minecraft.world.level.ChunkPos.getZ(k));
        var after=SlipTurns.plan(hub,roads,SlipTurns.choices(hub,roads,false).get(0),false,player.getUUID(),node->List.of(),new HashMap<>(),EditorServer.slipTerrain(level,false));
        for(var r:after)for(long k:SpatialRoads.Geometry.of(r).chunks())level.getChunk(net.minecraft.world.level.ChunkPos.getX(k),net.minecraft.world.level.ChunkPos.getZ(k));
        var change=EditorServer.planStructures(level,store,new EditHistory.Change(UUID.randomUUID(),List.of(),after));
        var geometry=EditorServer.validateChange(player,store,change);change=TerrainEdits.prepare(player,store,change,geometry);
        EditorServer.applyChange(player,store,store.graph.revision(),change,geometry);EditorServer.checkpoint(player,change);
    }
    public static List<UUID> rampHosts(net.minecraft.server.level.ServerPlayer p,double x,double y,double z){
        var store=GraphStorage.in(p.serverLevel());var roads=new ArrayList<RoadGraph.Segment>();
        var profile=new CrossSection("test_one_way",1,List.of(new CrossSection.Band("through",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4,0,"splineroads:road/asphalt")));
        for(int side:new int[]{-1,1}){
            var raw=JunctionWorldTests.street(p.getUUID(),x-64,y,z+side*10,x+64,y,z+side*10);
            var edge=raw.edge();
            roads.add(new RoadGraph.Segment(raw.start(),raw.end(),new RoadGraph.Edge(edge.id(),edge.owner(),edge.start(),edge.end(),edge.out(),edge.in(),profile,5,RoadGraph.Structure.AUTO)));
        }
        for(var road:roads){
            var geometry=List.of(SpatialRoads.Geometry.of(road));for(var k:geometry.get(0).chunks())p.serverLevel().getChunk(net.minecraft.world.level.ChunkPos.getX(k),net.minecraft.world.level.ChunkPos.getZ(k));
            var change=TerrainEdits.prepare(p,store,new EditHistory.Change(UUID.randomUUID(),List.of(),List.of(road)),geometry);
            EditorServer.applyChange(p,store,store.graph.revision(),change,geometry);EditorServer.checkpoint(p,change);
        }
        return roads.stream().map(r->r.edge().id()).toList();
    }
    @GameTest(template="flat_plot")
    public static void existingMainRoadsAndLaneRouting(GameTestHelper h){
        var store=empty();var level=h.getLevel();var p=FakePlayerFactory.get(level,new GameProfile(UUID.randomUUID(),"SRMainTest"));
        int y=level.getMaxBuildHeight()-64;var origin=h.absolutePos(new BlockPos(0,0,0));int x=origin.getX(),z=origin.getZ();
        var a=JunctionWorldTests.street(p.getUUID(),x-128,y+8,z,x+128,y+8,z);
        var b=JunctionWorldTests.street(p.getUUID(),x,y,z-128,x,y,z+128);
        var tag=new CompoundTag();var selected=new ListTag();
        for(var road:List.of(a,b)){
            store.graph.insert(store.graph.revision(),road);store.spatial.install(road);
            var choice=new CompoundTag();choice.putUUID("Id",road.edge().id());choice.putLong("Version",store.graph.versionOf(road.edge().id()));selected.add(choice);
        }
        tag.putBoolean("AdjustEndpoints",true);tag.put("Selected",selected);tag.putString("Style","CLOVERLEAF");tag.putString("Op","interchange");
        var change=EditorServer.changes(p,store,tag);
        h.assertTrue(change.before().size()==2&&tag.getList("InterchangePairs",Tag.TAG_COMPOUND).size()==4,"未识别异高主路的四个路臂");
        var approaches=change.after().stream().filter(s->s.edge().interchange()==null).toList();
        h.assertTrue(approaches.size()==4,"短主路需要四段延长接坡");
        var ends=new HashSet<UUID>();
        for(var road:change.after())if(road.edge().interchange()!=null){ends.add(road.start().id());ends.add(road.end().id());}
        h.assertTrue(approaches.stream().allMatch(s->ends.contains(s.start().id())||ends.contains(s.end().id())),"有接坡未连接模板");
        var laneA=LaneTapers.lanes(a.edge().profile()).get(1);var laneB=LaneTapers.lanes(b.edge().profile()).get(1);
        var start=a.ribbon().station(18).at(laneA.center());var end=b.ribbon().station(236).at(laneB.center());
        var raw=JunctionWorldTests.street(p.getUUID(),start.x(),start.y(),start.z(),end.x(),end.y(),end.z());
        var profile=StandardSections.ALL.stream().filter(v->v.section().id().equals("r1")).findFirst().orElseThrow().section();
        var draft=new RoadGraph.Segment(raw.start(),raw.end(),new RoadGraph.Edge(raw.edge().id(),p.getUUID(),raw.start().id(),raw.end().id(),raw.edge().out(),raw.edge().in(),profile,5,RoadGraph.Structure.AUTO));
        var input=new CompoundTag();input.put("StartPick",GraphStorage.choice(new LaneJunctions.Choice(a.edge().id(),laneA.id(),0,store.graph.versionOf(a.edge().id()))));
        input.put("EndPick",GraphStorage.choice(new LaneJunctions.Choice(b.edge().id(),laneB.id(),0,store.graph.versionOf(b.edge().id()))));
        var route=EditorServer.rampRoute(p,store,draft,input);
        var from=EditorServer.pick(store,input,"StartPick");var to=EditorServer.pick(store,input,"EndPick");
        store.spatial.checkContacts(route,from,to);
        var departure=RoadJunctions.connect(route.get(0),List.of(a,b),true,false,from,to);
        var arrival=RoadJunctions.connect(route.get(route.size()-1),List.of(a,b),false,true,from,to);
        h.assertTrue(departure.after().stream().anyMatch(s->s.start().socket()!=null)&&arrival.end().socket()!=null,"匝道未连接所选机动车道");
        var originals=List.of(a,b);var installed=new LinkedHashMap<UUID,RoadGraph.Segment>();
        for(var road:originals)installed.put(road.edge().id(),road);
        for(int i=0;i<route.size();i++){
            var layout=RoadJunctions.connect(route.get(i),installed.values(),i==0,i+1==route.size(),from,to);
            for(var old:layout.before())installed.remove(old.edge().id());
            for(var piece:layout.after())installed.put(piece.edge().id(),piece);
        }
        for(var road:installed.values())for(long key:SpatialRoads.Geometry.of(road).chunks())level.getChunk(net.minecraft.world.level.ChunkPos.getX(key),net.minecraft.world.level.ChunkPos.getZ(key));
        var build=new EditHistory.Change(UUID.randomUUID(),originals,List.copyOf(installed.values()));
        var geometry=EditorServer.validateChange(p,store,build);
        h.assertTrue(geometry.stream().anyMatch(g->g.segment().edge().profile().roadClass()==CrossSection.RoadClass.RAMP),"匝道和宿主道路未通过共同施工校验");
        h.succeed();
    }
    @GameTest(template="flat_plot",timeoutTicks=4800)
    public static void skewSiteLayoutPassesPreflight(GameTestHelper h){
        var store=empty();var level=h.getLevel();var player=FakePlayerFactory.get(level,new GameProfile(UUID.randomUUID(),"SRSiteTest"));
        player.setGameMode(GameType.CREATIVE);var at=h.absolutePos(new BlockPos(2600,0,2600));int x=at.getX(),z=at.getZ(),y=level.getMinBuildHeight()+12;
        var a=JunctionWorldTests.street(player.getUUID(),x-128,y+8,z,x+128,y+8,z);
        var b=JunctionWorldTests.street(player.getUUID(),x-30,y,z-128,x+30,y,z+128);
        var input=new CompoundTag();var selected=new ListTag();
        for(var s:List.of(a,b)){
            store.graph.insert(store.graph.revision(),s);store.spatial.install(s);var row=new CompoundTag();
            row.putUUID("Id",s.edge().id());row.putLong("Version",store.graph.versionOf(s.edge().id()));selected.add(row);
        }
        input.putBoolean("AdjustEndpoints",true);input.put("Selected",selected);input.putString("Op","interchange");input.putString("Style","CLOVERLEAF");
        var change=EditorServer.changes(player,store,input);var parts=new ArrayList<>(change.before());parts.addAll(change.after());
        var job=new ConstructionJobs.Job(UUID.randomUUID(),player.getUUID(),parts,store.graph.revision());job.removalCount=change.before().size();job.editRequest=input;
        h.onEachTick(()->{
            if(job.needed!=null)for(long key:job.needed)level.getChunk(net.minecraft.world.level.ChunkPos.getX(key),net.minecraft.world.level.ChunkPos.getZ(key));
            for(int i=0;i<6&&job.phase==ConstructionJobs.Phase.PLAN&&!job.paused;i++){
                int cursor=job.cursor();ConstructionJobs.advance(level,store,player,job);if(cursor==job.cursor())break;
            }
            if(job.paused)throw new IllegalStateException("现场菱形预检 "+job.cursor()+"/"+parts.size()+" "+job.message);
            if(job.phase==ConstructionJobs.Phase.REVIEW){h.assertTrue(store.graph.edges().size()==2,"预检修改了现场");h.succeed();}
        });
    }
    @GameTest(template="flat_plot")
    public static void templateLaneAttachment(GameTestHelper h){
        var owner=UUID.randomUUID();var plan=InterchangeLayout.place(InterchangeLayout.Style.DIAMOND,owner,new Point3(32,100,24),.23,true);
        var road=plan.roads().stream().filter(s->s.edge().profile().roadClass()==CrossSection.RoadClass.RAMP&&s.ribbon().length()>50).findFirst().orElseThrow();
        var path=road.ribbon();var a=path.station(path.length()*.43);var lane=LaneTapers.lanes(road.edge().profile()).get(0);
        var p=a.at(lane.center());var raw=JunctionWorldTests.street(owner,p.x(),p.y()+lane.height(),p.z(),p.x()+36,p.y()+9,p.z()+42);
        var edge=raw.edge();var branch=new RoadGraph.Segment(raw.start(),raw.end(),new RoadGraph.Edge(edge.id(),owner,edge.start(),edge.end(),edge.out(),edge.in(),road.edge().profile(),5,RoadGraph.Structure.AUTO));
        var pick=new LaneJunctions.Choice(road.edge().id(),lane.id(),0,0,road.edge().alignment());
        var layout=RoadJunctions.connect(branch,List.of(road),true,false,pick,null);
        var withSocket=layout.after().stream().filter(s->s.start().socket()!=null).findFirst().orElseThrow();
        h.assertTrue(layout.after().stream().anyMatch(s->LaneJunctions.sitsOnLane(withSocket.start(),s)),"模板车道接点未保留在宿主车道上");
        var bent=road.edge().interchange().bend(road,road.edge().out().add(new Point3(0,4,3)),road.edge().in());
        h.assertTrue(bent.knots().get(0).point().equals(road.start().position())&&bent.knots().get(bent.knots().size()-1).point().equals(road.end().position()),"局部编辑移动了端口");
        h.succeed();
    }
    @GameTest(template="flat_plot")
    public static void placedTurnHandleAndRemoval(GameTestHelper h){
        var player=FakePlayerFactory.get(h.getLevel(),new GameProfile(UUID.randomUUID(),"SRNetworkTest"));
        player.setGameMode(GameType.CREATIVE);var owner=player.getUUID();var store=empty();
        var plan=InterchangeLayout.place(InterchangeLayout.Style.TRUMPET,owner,new Point3(100,120,100),0,false);
        var ramp=plan.roads().stream().filter(s->s.edge().profile().roadClass()==CrossSection.RoadClass.RAMP).findFirst().orElseThrow();
        var pieces=new ArrayList<>(plan.roads().stream().filter(s->s.edge().alignment().equals(ramp.edge().alignment())).toList());
        pieces.add(plan.roads().stream().filter(s->!s.edge().profile().roadClass().connector()).findFirst().orElseThrow());
        for(var s:pieces){store.graph.insert(store.graph.revision(),s);store.spatial.install(s);}
        var row=new CompoundTag();row.putUUID("Id",ramp.edge().id());row.putLong("Version",store.graph.versionOf(ramp.edge().id()));
        var selected=new ListTag();selected.add(row);var request=new CompoundTag();request.put("Selected",selected);
        request.putString("Op","handle");request.putBoolean("Outgoing",true);request.put("Position",GraphStorage.point(ramp.edge().out().add(new Point3(0,1,0))));
        var edited=EditorServer.changes(player,store,request);
        h.assertTrue(edited.after().size()==1&&edited.after().get(0).start().equals(ramp.start())&&!edited.after().get(0).ribbon().equals(ramp.ribbon()),"局部曲线柄没有单独改变所选匝道");
        request.putString("Op","deleteTurn");var removed=EditorServer.changes(player,store,request);
        h.assertTrue(removed.after().isEmpty()&&removed.before().size()==pieces.size()-1&&removed.before().stream().allMatch(s->s.edge().alignment().equals(ramp.edge().alignment())),"拆转向的范围错误");
        h.succeed();
    }
    @GameTest(template="flat_plot")
    public static void bulkLimitsAndTwoClearanceConflicts(GameTestHelper h){
        var level=h.getLevel();var p=FakePlayerFactory.get(level,new GameProfile(UUID.randomUUID(),"SRProperties"));
        p.setGameMode(GameType.CREATIVE);var store=empty();var anchor=h.absolutePos(new BlockPos(8,0,8));
        double x=anchor.getX(),z=anchor.getZ(),y=level.getMaxBuildHeight()-24;
        var selected=new ListTag();var ids=new HashSet<UUID>();
        for(double offset:new double[]{-9,9}){
            var road=JunctionWorldTests.street(p.getUUID(),x+offset,y,z-8,x+offset,y,z+8);
            store.graph.insert(store.graph.revision(),road);store.spatial.install(road);var id=road.edge().id();ids.add(id);
            for(var chunk:store.spatial.get(id).chunks())level.getChunk(net.minecraft.world.level.ChunkPos.getX(chunk),net.minecraft.world.level.ChunkPos.getZ(chunk));
            var row=new CompoundTag();row.putUUID("Id",id);row.putLong("Version",store.graph.versionOf(id));selected.add(row);
        }
        var input=new CompoundTag();input.putString("Op","speedLimit");input.putInt("SpeedLimit",65);input.put("Selected",selected);
        var edit=EditorServer.changes(p,store,input);
        h.assertTrue(edit.after().size()==2&&edit.after().stream().allMatch(road->GraphStorage.readSegment(GraphStorage.writeSegment(road)).edge().profile().equals(store.graph.segment(road.edge().id()).edge().profile().withSpeedLimit(65))),"批量限速覆盖了其他断面字段或未保存");
        var cross=JunctionWorldTests.street(p.getUUID(),x-18,y+2,z,x+18,y+2,z);var hits=new HashSet<UUID>();
        store.spatial.validate(SpatialRoads.Geometry.of(cross),Set.of(),node->List.of(),(id,issue,kind)->hits.add(id));
        h.assertTrue(hits.equals(ids),"预检漏掉同一段路的第二个冲突");h.succeed();
    }
    @GameTest(template="flat_plot",timeoutTicks=3600)
    public static void stampBuildReloadAndRollBack(GameTestHelper h){
        stamp(h,InterchangeLayout.Style.TRUMPET,false);
    }
    @GameTestGenerator
    public static Collection<TestFunction> remainingStamps(){
        if(!Boolean.getBoolean("sr.allStamps"))return List.of();
        var tests=new ArrayList<TestFunction>();
        for(var style:InterchangeLayout.Style.values()){
            String id=style.name().toLowerCase(Locale.ROOT);
            var filter=System.getProperty("sr.stampStyles","");
            if(!filter.isBlank()&&!Arrays.asList(filter.toLowerCase(Locale.ROOT).split(",")).contains(id))continue;
            for(boolean site:new boolean[]{false,true}){
                if(site&&Boolean.getBoolean("sr.placementOnly"))continue;
                // In the isolated stamp suite the ordinary annotated trumpet test is outside the enabled namespace.
                if(!site&&(Boolean.getBoolean("sr.siteOnly")||style==InterchangeLayout.Style.TRUMPET&&!Boolean.getBoolean("sr.stampReview")))continue;
                String test=(site?"site_":"stamp_")+id;
                String namespace=Boolean.getBoolean("sr.stampReview")?"sr_stamp:":"splineroads:";
                tests.add(new TestFunction(test,namespace+test,namespace+"flat_plot",net.minecraft.world.level.block.Rotation.NONE,30000,0,true,h->stamp(h,style,site)));
            }
        }
        return tests;
    }
    private static void stamp(GameTestHelper h,InterchangeLayout.Style style,boolean site){
        try{stampInWorld(h,style,site);}catch(BuildWorkload.NeedsChunks e){
            throw new IllegalStateException("区块 "+new net.minecraft.world.level.ChunkPos(e.chunk)+" "+Arrays.toString(e.getStackTrace()).substring(0,Math.min(680,Arrays.toString(e.getStackTrace()).length())),e);
        }
    }
    private static void stampInWorld(GameTestHelper h,InterchangeLayout.Style style,boolean site){
        var dimension=net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.DIMENSION,new net.minecraft.resources.ResourceLocation("splineroads","flat_interchange_test"));
        var level=Objects.requireNonNull(h.getLevel().getServer().getLevel(dimension),"未载入立交测试平坦维度");
        var p=FakePlayerFactory.get(level,new GameProfile(UUID.randomUUID(),"SRStampTest"));p.setGameMode(GameType.CREATIVE);
        // The A fixtures leave their original roads in place after rollback. Each generated case needs its own terrain.
        var at=h.absolutePos(new BlockPos(1700+2048*style.ordinal(),0,site?3748:1700));
        var center=new Point3(at.getX(),level.getMinBuildHeight()+16,at.getZ());
        var store=empty();var tag=new CompoundTag();tag.putBoolean("Place",true);tag.putString("Style",style.name());tag.putString("Op","interchange");tag.put("Center",GraphStorage.point(center));
        if(style.selectableLoops())tag.putInt("LoopMask",site?6:style.defaultLoops());
        var originals=new ArrayList<RoadGraph.Segment>();
        if(site){
            tag.remove("Place");tag.putBoolean("AdjustEndpoints",true);
            var selected=new ListTag();
            var hub=new RoadGraph.Node(UUID.randomUUID(),center);
            var ports=InterchangeLayout.place(style,p.getUUID(),center,0,false).ports().stream()
                .map(port->port.position().sub(center)).sorted(Comparator.comparingDouble(v->Math.atan2(v.z(),v.x()))).toList();
            for(var v:ports){
                double angle=Math.atan2(v.z(),v.x())+.04*Math.sin(2*Math.atan2(v.z(),v.x()));
                var road=JunctionWorldTests.street(p.getUUID(),center.x(),center.y(),center.z(),center.x()+140*Math.cos(angle),center.y(),center.z()+140*Math.sin(angle));
                road=road.reshaped(hub,road.end(),road.edge().out(),road.edge().in());
                originals.add(road);
                var geometry=List.of(SpatialRoads.Geometry.of(road));
                for(var k:geometry.get(0).chunks()){
                    int cx=net.minecraft.world.level.ChunkPos.getX(k),cz=net.minecraft.world.level.ChunkPos.getZ(k);
                    for(int tx=cx-1;tx<=cx+1;tx++)for(int tz=cz-1;tz<=cz+1;tz++)level.getChunk(tx,tz);
                }
                var setup=new EditHistory.Change(UUID.randomUUID(),List.of(),List.of(road));
                var initial=loadForPreview(level,()->TerrainEdits.prepare(p,store,setup,geometry));
                EditorServer.applyChange(p,store,store.graph.revision(),initial,geometry);EditorServer.checkpoint(p,initial);
                var row=new CompoundTag();row.putUUID("Id",road.edge().id());row.putLong("Version",store.graph.versionOf(road.edge().id()));selected.add(row);
            }
            tag.put("Selected",selected);
        }
        var change=loadForPreview(level,()->EditorServer.changes(p,store,tag));
        if(site)h.assertTrue(tag.getList("InterchangePairs",Tag.TAG_COMPOUND).size()==style.arms,"未接齐全部路臂");
        var response=new CompoundTag();var job=store.jobs.enqueueEdit(p,store,change,tag,response);
        var queue=store.jobs.save();var sections=queue.getCompound(0).getList("Sections",Tag.TAG_COMPOUND);
        var roads=sections.stream().map(v->GraphStorage.readSegment((CompoundTag)v)).toList();
        h.assertTrue(new HashSet<>(roads).equals(new HashSet<>(java.util.stream.Stream.concat(change.before().stream(),change.after().stream()).toList())),"立交分段序列化丢失模板或节点");
        job.speed=ConstructionJobs.Speed.FAST;
        boolean[] replayed={false};
        h.onEachTick(()->{
            if(job.needed!=null)for(long key:job.needed)level.getChunk(net.minecraft.world.level.ChunkPos.getX(key),net.minecraft.world.level.ChunkPos.getZ(key));
            for(int i=0;i<6&&job.active()&&!job.paused;i++){
                int cursor=job.cursor();ConstructionJobs.advance(level,store,p,job);
                // GameTestServer advances simulated ticks without pacing while the region I/O worker runs in real time.
                // Wait for the actual chunk writes so an idle poll cannot use up the test's tick budget.
                TerrainJournal.finishQueued(level);
                if(cursor==job.cursor())break;
            }
            if(job.paused)throw new IllegalStateException("立交施工 "+job.phase+" "+job.cursor()+"/"+job.sections.size()+" · "+job.message);
            if(job.phase==ConstructionJobs.Phase.REVIEW)job.phase=ConstructionJobs.Phase.BUILD;
            if(job.phase==ConstructionJobs.Phase.DONE){
                h.assertTrue(!java.nio.file.Files.exists(TerrainJournal.file(level)),"施工完成时区块存盘尚未结束");
                if(style==InterchangeLayout.Style.CLOVERLEAF||style.selectableLoops())
                    checkWeaving(h,store,style,site,tag.getInt("LoopMask"));
                if(site)for(var port:tag.getList("FittedPorts",Tag.TAG_COMPOUND)){
                    var pos=GraphStorage.point((CompoundTag)port);
                    var outer=change.after().stream().filter(s->s.edge().interchange()==null).filter(s->s.start().position().distance(pos)<.001||s.end().position().distance(pos)<.001).findFirst().orElseThrow();
                    if(style==InterchangeLayout.Style.TURBINE){
                        var inner=change.after().stream().filter(s->s.edge().interchange()!=null&&(s.start().position().distance(pos)<.001||s.end().position().distance(pos)<.001)).findFirst().orElseThrow();
                        var path=inner.ribbon();var row=path.station(inner.start().position().distance(pos)<.001?0:path.length());
                        h.assertTrue(Math.abs(row.widthScale()*inner.edge().profile().width()-outer.edge().profile().width())<.001,"涡轮外端路宽未与原路连续 "+pos);
                    }
                }
                if(style==InterchangeLayout.Style.DIAMOND)checkDiamondTerminals(h,level,store);
                if(style==InterchangeLayout.Style.SPUI){
                    var hub=store.graph.nodes().stream().map(n->store.spatial.hub(n.id())).filter(Objects::nonNull).filter(v->v.cuts().size()==4).findFirst().orElseThrow();
                    h.assertTrue(hub.options().stream().anyMatch(t->t.movement().equals("左转"))&&!hub.deck().isEmpty(),"单点中心路口缺可编辑进口");
                    var request=new CompoundTag();request.putString("Op","turn");request.putUUID("Node",hub.node().id());
                    var selected=new ListTag();
                    for(var id:hub.cuts().keySet()){var row=new CompoundTag();row.putUUID("Id",id);row.putLong("Version",store.graph.versionOf(id));selected.add(row);}
                    request.put("Selected",selected);var allowed=hub.turns().stream().filter(t->t.movement().equals("左转")).findFirst().orElseThrow();
                    var edit=GraphStorage.turn(allowed.key());edit.putBoolean("Enabled",false);var edits=new ListTag();edits.add(edit);request.put("Turns",edits);
                    var proposed=EditorServer.changes(p,store,request);
                    h.assertTrue(proposed.after().stream().anyMatch(s->List.of(s.start(),s.end()).stream().anyMatch(n->Boolean.FALSE.equals(n.rules().get(allowed.key())))),"单点中心不能通过玩家编辑入口修改左转");
                }
                h.assertTrue(store.graph.edges().size()==change.after().size(),"立交施工未发布全部道路");
                h.assertTrue(store.graph.edges().stream().filter(e->e.interchange()!=null).count()==change.after().stream().filter(s->s.edge().interchange()!=null).count(),"模板组信息丢失");
                if(style==InterchangeLayout.Style.TRUMPET)h.assertTrue(store.graph.edges().stream().anyMatch(e->e.interchange()!=null&&!e.profile().roadClass().connector()&&!store.spatial.mouthPaint(e.id()).isEmpty()),"主路在模板匝道口未给标线与护栏留出开口");
                var undo=store.history.pending(job.owner,true);
                h.assertTrue(undo.id().equals(job.id),"整组立交没有进入撤销历史");
                store.jobs.replay(p,store,undo.id(),true,new CompoundTag());
            }
            if(job.phase==ConstructionJobs.Phase.CANCELLED&&style==InterchangeLayout.Style.TRUMPET&&!site&&!replayed[0]){
                replayed[0]=true;var redo=store.history.pending(job.owner,false);h.assertTrue(redo.id().equals(job.id),"重做没有指向同一组施工");
                store.jobs.replay(p,store,redo.id(),false,new CompoundTag());return;
            }
            if(job.phase==ConstructionJobs.Phase.CANCELLED){
                h.assertTrue(!java.nio.file.Files.exists(TerrainJournal.file(level)),"回滚完成时区块存盘尚未结束");
                h.assertTrue(store.graph.edges().size()==originals.size()&&originals.stream().allMatch(s->s.equals(store.graph.segment(s.edge().id()))),"回滚未还原现场路网");
                System.out.println("STAMP "+(site?"A ":"B ")+style+" built and rolled back "+change.after().size()+" segments");h.succeed();
            }
        });
    }
    private static void checkWeaving(GameTestHelper h,GraphStorage store,InterchangeLayout.Style style,boolean site,int mask){
        var roads=store.graph.edges().stream().filter(e->e.interchange()!=null).map(e->store.graph.segment(e.id())).toList();
        if(style==InterchangeLayout.Style.CLOVERLEAF)mask=15;
        int expected=Integer.bitCount(mask|((mask>>1)|((mask&1)<<3)));
        var lanes=roads.stream().filter(s->InterchangeLayout.weavingSide(s.edge().profile())!=0)
            .collect(java.util.stream.Collectors.groupingBy(s->s.edge().alignment()));
        h.assertTrue(lanes.size()==expected,"共通段数 "+lanes.size()+" / "+expected);
        var loops=roads.stream().filter(s->s.edge().interchange().name().endsWith(" 环绕")).toList();
        int hits=0;
        for(var chain:lanes.values()){
            chain.sort(Comparator.comparingDouble(s->s.edge().paintPhase()));
            h.assertTrue(loops.stream().anyMatch(r->r.end().id().equals(chain.get(0).start().id()))
                ||loops.stream().anyMatch(r->r.start().id().equals(chain.get(chain.size()-1).end().id())),"集散道未连接所服务的回环");
            for(var road:chain){
                var path=store.spatial.ribbon(road.edge().id());double width=road.edge().profile().width();
                for(double f:List.of(.15,.5,.85)){
                    var st=path.station(path.length()*f);
                    for(double w:List.of(-.45,-.25,0.,.25,.45)){
                        var head=st.at(width*w).add(new Point3(0,.5,0));
                        h.assertTrue(store.spatial.solid(road.edge().id()).stream().anyMatch(d->Math.abs(d.ray(head,new Point3(0,-1,0))-.5)<.02),"共通段未拥有完整碰撞 "+f+"/"+w);
                        hits++;
                    }
                }
                var st=path.station(path.length()/2);var p=st.center();
                if(p.distance(chain.get(0).start().position())<12||p.distance(chain.get(chain.size()-1).end().position())<12)continue;
                var nearby=store.spatial.query(p.x()-width,p.z()-width,p.x()+width,p.z()+width);
                var parts=nearby.stream().flatMap(g->store.spatial.fixtures(g.segment().edge().id()).stream())
                    .filter(part->part.solid()&&part.height()>.09).toList();
                int side=InterchangeLayout.weavingSide(road.edge().profile());
                for(double lateral=-width/2+.15;lateral<=width/2-.149;lateral+=.1){
                    var at=st.at(lateral);
                    double ray=parts.stream().flatMap(part->part.collision().stream())
                        .mapToDouble(d->d.ray(at.add(new Point3(0,1.8,0)),new Point3(0,-1,0))).min().orElse(Double.POSITIVE_INFINITY);
                    if(Math.abs(lateral+side*(width/2-.15))<.01)h.assertTrue(ray<1.73,"交织区外侧护栏断开");
                    if(lateral*side>-(width/2-.75))h.assertTrue(ray>1.73,"交织区内部残留护栏 "+lateral);
                }
            }
        }
        System.out.println("WEAVE "+(site?"A ":"B ")+style+" mask="+mask+" pairs="+lanes.size()+" collision samples="+hits);
    }
    private static void checkDiamondTerminals(GameTestHelper h,net.minecraft.server.level.ServerLevel level,GraphStorage store){
        var hubs=store.spatial.hubs().stream().filter(hub->hub.cuts().size()==4).toList();
        h.assertTrue(hubs.size()==2,"普通菱形应有两个完整四臂路口");
        h.assertTrue(store.graph.edges().stream().noneMatch(e->e.interchange()!=null&&e.interchange().junctionFill()),"普通菱形仍使用扇形填充路段");
        var down=new Point3(0,-1,0);
        int hits=0;
        for(var hub:hubs){
            var arms=hub.cuts().keySet().stream().map(store.graph::segment)
                .map(s->GraphStorage.readSegment(GraphStorage.writeSegment(s))).toList();
            var preview=RoadJunctions.hub(hub.node(),arms);
            h.assertTrue(preview!=null&&preview.cuts().equals(hub.cuts()),"菱形预览与建成端面的切点不同");
            for(var road:arms){
                var path=road.ribbon();var profile=road.edge().profile();var id=road.edge().id();
                var deck=new ArrayList<>(hub.deck());deck.addAll(store.spatial.solid(id));
                boolean starts=road.start().id().equals(hub.node().id());
                double cut=preview.cuts().get(id);
                var trimmed=starts?path.trim(cut,path.length()):path.trim(0,path.length()-cut);
                var previewDeck=new ArrayList<>(preview.deck());previewDeck.addAll(RoadEnvelope.decks(trimmed,profile,road.edge().clearance()));
                for(var lane:LaneTapers.lanes(profile))for(double delta:new double[]{-1,-.2,0,.2,1}){
                    double distance=cut+delta;
                    var station=path.station(starts?distance:path.length()-distance);
                    for(double fraction:new double[]{-.35,0,.35}){
                        var point=station.at(lane.center()+fraction*lane.width()).add(new Point3(0,lane.height(),0));
                        var origin=point.add(new Point3(0,.2,0));
                        h.assertTrue(previewDeck.stream().anyMatch(f->Math.abs(f.ray(origin,down)-.2)<.025),"菱形预览车道存在端面缺口 "+point);
                        h.assertTrue(deck.stream().anyMatch(f->Math.abs(f.ray(origin,down)-.2)<.025),"菱形端面与机动车道的接缝缺少连续碰撞 "+point);
                        var foot=new net.minecraft.world.phys.AABB(point.x()-.001,point.y()-.02,point.z()-.001,point.x()+.001,point.y()+.02,point.z()+.001);
                        h.assertTrue(store.spatial.collisionShapes(level,foot).stream().anyMatch(shape->Math.abs(shape.bounds().maxY-point.y())<.025),"菱形车道缺少实体碰撞 "+point);
                        hits++;
                    }
                }
            }
        }
        System.out.println("DIAMOND terminals: "+hits+" lane samples matched preview, built deck and entity collision");
    }
    private static <T> T loadForPreview(net.minecraft.server.level.ServerLevel level,java.util.function.Supplier<T> preview){
        var loaded=new HashSet<Long>();while(true)try{return preview.get();}catch(BuildWorkload.NeedsChunks wait){
            if(!loaded.add(wait.chunk)||loaded.size()>4096)throw wait;
            level.getChunk(net.minecraft.world.level.ChunkPos.getX(wait.chunk),net.minecraft.world.level.ChunkPos.getZ(wait.chunk));
        }
    }
    private InterchangeWorldTests(){}
}
