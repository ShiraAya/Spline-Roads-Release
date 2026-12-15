package com.sora.splineroads.editor;

import com.mojang.authlib.GameProfile;
import com.sora.splineroads.graph.*;
import com.sora.splineroads.rail.RailSelection;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.gametest.*;

@GameTestHolder("sr_create")
@PrefixGameTestTemplate(false)
public final class CreateRailWorldTests {
    @GameTestGenerator
    public static Collection<TestFunction> actualTracksAndEmbankment(){
        if(!net.minecraftforge.fml.ModList.get().isLoaded("create"))return List.of();
        return List.of(new TestFunction("create_rail","sr_create:track_and_embankment","splineroads:flat_plot",
                net.minecraft.world.level.block.Rotation.NONE,500,0,true,h->{
                    try{verify(h.getLevel(),h.absolutePos(new BlockPos(8,12,8)));h.succeed();}
                    catch(Exception error){throw new IllegalStateException(error);}
                }));
    }
    static void verify(ServerLevel level,BlockPos base) throws Exception {
        if(!RailSelection.createAvailable())throw new AssertionError("Create API unavailable");
        var block=BuiltInRegistries.BLOCK.get(new ResourceLocation("create","track"));
        var straight=state(block.defaultBlockState(),"shape","xo");
        var start=base;var turn=base.offset(8,0,0);var target=turn.offset(8,0,8);var end=target.south(7);
        for(int x=-8;x<28;x++)for(int z=-8;z<29;z++)
            level.setBlock(base.offset(x,-4,z),Blocks.STONE.defaultBlockState(),2);
        for(int i=0;i<=8;i++)level.setBlock(start.east(i),straight,2);
        for(int i=0;i<=7;i++)level.setBlock(target.south(i),state(straight,"shape","zo"),2);
        level.setBlock(turn,state(straight,"turn","true"),2);
        level.setBlock(target,state(state(straight,"shape","zo"),"turn","true"),2);
        var couple=Class.forName("net.createmod.catnip.data.Couple");
        var pair=couple.getMethod("create",Object.class,Object.class);
        var material=Class.forName("com.simibubi.create.content.trains.track.TrackMaterial");
        var curveType=Class.forName("com.simibubi.create.content.trains.track.BezierConnection");
        var constructor=curveType.getConstructor(couple,couple,couple,couple,boolean.class,boolean.class,material);
        var ab=new Vec3(1,0,0);var ba=new Vec3(0,0,-1);var up=new Vec3(0,1,0);
        var curve=constructor.newInstance(pair.invoke(null,turn,target),
                pair.invoke(null,Vec3.atBottomCenterOf(turn).add(ab.scale(.5)),Vec3.atBottomCenterOf(target).add(ba.scale(.5))),
                pair.invoke(null,ab,ba),pair.invoke(null,up,up),true,false,material.getField("ANDESITE").get(null));
        var endpoint=Objects.requireNonNull(level.getBlockEntity(turn));
        var add=endpoint.getClass().getMethod("addConnection",curveType);
        add.invoke(endpoint,curve);add.invoke(level.getBlockEntity(target),curveType.getMethod("secondary").invoke(curve));
        var owner=UUID.randomUUID();
        CreateCurveFixture.install(level,base.offset(0,0,22)).verify(level,owner);
        var slopeStart=base.offset(0,0,-7);
        level.setBlock(slopeStart,straight,2);level.setBlock(slopeStart.east(),state(straight,"shape","ae"),2);
        var uphill=slopeStart.offset(2,1,0);level.setBlock(uphill,straight,2);
        var grade=RailSelection.read(owner,level,slopeStart,uphill).join();
        if(grade.points().get(grade.points().size()-1).y()-grade.points().get(0).y()!=1)
            throw new AssertionError("Create ascending track elevation missing");
        var isolated=uphill.east(2);level.setBlock(isolated,straight,2);
        try{RailSelection.read(owner,level,slopeStart,isolated).join();throw new AssertionError("Accepted disconnected track");}
        catch(IllegalArgumentException expected){/* disconnected */}
        var diagonal=base.offset(-6,0,18);
        for(int i=0;i<5;i++)level.setBlock(diagonal.offset(i,0,i),state(straight,"shape","pd"),2);
        if(RailSelection.read(owner,level,diagonal,diagonal.offset(4,0,4)).join().sources().size()!=4)
            throw new AssertionError("Create diagonal links missing");
        var path=RailSelection.read(owner,level,start,end).join();
        var mid=(Vec3)curveType.getMethod("getPosition",double.class).invoke(curve,.5);
        if(path.points().stream().mapToDouble(p->p.distance(new Point3(mid.x,mid.y,mid.z))).min().orElseThrow()>1.2)
            throw new AssertionError("Bezier samples missing");
        var reverse=RailSelection.read(owner,level,end,start).join();
        if(!new HashSet<>(path.sources()).equals(new HashSet<>(reverse.sources())))throw new AssertionError("source IDs depend on travel direction");
        var player=FakePlayerFactory.get(level,new GameProfile(owner,"CreateBedQA"));
        player.setPos(start.getCenter());player.setGameMode(net.minecraft.world.level.GameType.CREATIVE);
        var bed=RailBeds.joined(List.of(path),RailFittings.DEFAULT,0);
        var a=new RoadGraph.Node(UUID.randomUUID(),bed.path().points().get(0));var b=new RoadGraph.Node(UUID.randomUUID(),bed.path().points().get(bed.path().points().size()-1));
        var policy=BoundaryMesh.Policy.EMBANKMENT;
        var edge=new RoadGraph.Edge(UUID.randomUUID(),owner,a.id(),b.id(),a.position(),b.position(),RailBeds.profile(bed.width(),true),6,
                RoadGraph.Structure.GROUND,bed.path(),policy,policy,true);
        var seg=new RoadGraph.Segment(a,b,edge);var store=GraphStorage.in(level);
        var before=endpoint.saveWithoutMetadata().getList("Connections",10).copy();
        VisualFeedbackScene.build(player,store,List.of(seg));
        if(!before.equals(endpoint.saveWithoutMetadata().getList("Connections",10))||level.getBlockEntity(turn)!=endpoint
                ||!RailSelection.read(owner,level,start,end).join().equals(path))throw new AssertionError("Construction modified the railway");
        var mesh=store.spatial.boundary(level,store.spatial.get(edge.id()));
        if(mesh.faces().stream().noneMatch(f->f.material().equals("minecraft:gravel"))||
           mesh.faces().stream().noneMatch(f->f.material().equals("minecraft:coarse_dirt"))||mesh.collision().isEmpty())
            throw new AssertionError("Layered embankment faces or contacts missing");
        if(mesh.faces().stream().noneMatch(BoundaryMesh.Face::endCap))throw new AssertionError("Missing exposed end cap");
        var slope=mesh.faces().stream().filter(face->face.material().equals("minecraft:coarse_dirt")
            && Math.abs(face.a().y()-face.c().y())>.08).findFirst().orElseThrow();
        var center=slope.a().add(slope.b()).add(slope.c()).mul(1./3);
        var contact=new net.minecraft.world.phys.AABB(center.x()-.06,center.y()-.15,center.z()-.06,center.x()+.06,center.y()+.15,center.z()+.06);
        if(!ContinuousCollision.blockShapes(List.of(),level,contact,player).iterator().hasNext())throw new AssertionError("Missing player slope contact");
        var loaded=GraphStorage.read(store.save(new CompoundTag())).graph.segment(edge.id()).edge();
        if(!loaded.rail().equals(edge.rail())||!loaded.leftBoundary().equals(policy))throw new AssertionError("Railbed save roundtrip");
        var req=new CompoundTag();req.putString("Op","railStyle");
        var selections=new net.minecraft.nbt.ListTag();var selection=new CompoundTag();selection.putUUID("Id",edge.id());
        selection.putLong("Version",store.graph.versionOf(edge.id()));selections.add(selection);req.put("Selected",selections);
        var revised=EditorServer.changes(player,store,req);
        if(revised.after().stream().noneMatch(road->road.edge().profile().id().equals("mtr_bed")&&road.edge().rail().equals(edge.rail())))
            throw new AssertionError("Editing existing railbed style lost the original track");
        var change=new EditHistory.Change(UUID.randomUUID(),List.of(store.graph.segment(edge.id())),List.of());
        var geom=EditorServer.validateChange(player,store,change);
        change=TerrainEdits.prepare(player,store,change,geom);
        EditorServer.applyChange(player,store,store.graph.revision(),change,geom);EditorServer.checkpoint(player,change);
        if(!RailSelection.read(owner,level,start,end).join().equals(path))throw new AssertionError("Removal modified the railway");
    }
    @SuppressWarnings({"rawtypes","unchecked"})
    private static BlockState state(BlockState state,String key,String value){
        var p=(net.minecraft.world.level.block.state.properties.Property)state.getBlock().getStateDefinition().getProperty(key);
        return state.setValue(p,(Comparable)p.getValue(value).orElseThrow());
    }
}
