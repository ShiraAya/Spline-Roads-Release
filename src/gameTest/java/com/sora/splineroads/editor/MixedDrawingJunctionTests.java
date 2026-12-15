package com.sora.splineroads.editor;

import java.util.*;
import com.mojang.authlib.GameProfile;
import com.sora.splineroads.graph.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.*;
import net.minecraft.resources.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.gametest.*;

@GameTestHolder("splineroads") @PrefixGameTestTemplate(false)
public final class MixedDrawingJunctionTests {
    private enum Mode { LINE, ARC, FREE }
    private record Drawing(Mode mode,List<RoadGraph.Segment> path,CompoundTag input){}

    private static Drawing draw(ServerPlayer p,Mode mode,Point3 a,Point3 guide,Point3 b){
        var start=new RoadGraph.Node(UUID.randomUUID(),a);var end=new RoadGraph.Node(UUID.randomUUID(),b);
        var line=RoadCurve.line(a,b);
        var road=new RoadGraph.Segment(start,end,new RoadGraph.Edge(UUID.randomUUID(),p.getUUID(),start.id(),end.id(),
                line.out(),line.in(),CrossSection.TWO_LANE,5,RoadGraph.Structure.GROUND));
        var input=new CompoundTag();
        if(mode==Mode.ARC)input.put("ArcThrough",GraphStorage.point(guide));
        if(mode==Mode.FREE){var via=new ListTag();via.add(GraphStorage.point(guide));input.put("Via",via);}
        return new Drawing(mode,BridgeDesign.prepare(EditorServer.pathSegments(p,road,input)),input);
    }
    private static EditorServer.Candidate commit(ServerPlayer p,GraphStorage store,Drawing drawing){
        var reply=new CompoundTag();
        if(drawing.mode()==Mode.LINE)EditorServer.prepareRoad(p,store,drawing.path().get(0),drawing.input(),reply);
        else EditorServer.prepareRoute(p,store,drawing.path(),drawing.input(),reply);
        if(!reply.hasUUID("Token"))throw new AssertionError("Expected an immediate preview for this loaded short road: "+reply);
        var candidate=EditorServer.takeCandidate(p,reply.getUUID("Token"));
        if(reply.getList("Crossings",Tag.TAG_COMPOUND).size()!=candidate.junctions().size())
            throw new AssertionError("Client preview packet lost a junction");
        EditorServer.finish(p,candidate,store,new CompoundTag());
        return candidate;
    }
    @GameTest(template="flat_plot",timeoutTicks=600)
    public static void allDrawingModesTee(GameTestHelper h){matrix(h,false);}
    @GameTest(template="flat_plot",timeoutTicks=600)
    public static void allDrawingModesCross(GameTestHelper h){matrix(h,true);}
    private static void matrix(GameTestHelper h,boolean crossing){
        var dimension=ResourceKey.create(Registries.DIMENSION,new ResourceLocation("splineroads","flat_interchange_test"));
        var level=Objects.requireNonNull(h.getLevel().getServer().getLevel(dimension));
        var pos=h.absolutePos(new BlockPos(5920,0,crossing?-6100:-6230));
        var base=new Point3(pos.getX()+.5,level.getMinBuildHeight()+4,pos.getZ()+.5);
        var player=FakePlayerFactory.get(level,new GameProfile(UUID.randomUUID(),"SRDrawingQA"));
        player.setGameMode(GameType.CREATIVE);player.moveTo(base.x(),base.y(),base.z());
        var cp=new ChunkPos(BlockPos.containing(base.x(),base.y(),base.z()));
        for(int x=-3;x<=3;x++)for(int z=-3;z<=3;z++)level.getChunk(cp.x+x,cp.z+z);
        for(var main:Mode.values())for(var side:Mode.values()){
            try{scenario(player,base,main,side,crossing);}
            catch(RuntimeException|AssertionError ex){throw new AssertionError(main+" / "+side+" "+(crossing?"X":"T")+": "+ex.getMessage(),ex);}
        }
        h.succeed();
    }
    private static void scenario(ServerPlayer p,Point3 base,Mode main,Mode side,boolean crossing){
        var tag=new CompoundTag();tag.putInt("Schema",1);var original=GraphStorage.read(tag);
        var draw=draw(p,main,base.add(new Point3(-29,0,0)),base.add(new Point3(0,0,-6)),base.add(new Point3(29,0,0)));
        if(!commit(p,original,draw).junctions().isEmpty())throw new AssertionError("A single alignment contains a junction");
        var store=GraphStorage.read(original.save(new CompoundTag()));
        var segment=draw.path().get(draw.path().size()-1);
        double t=main==Mode.LINE?.51:.07;
        var at=segment.curve().at(t);var f=segment.curve().tangent(t);var along=f.mul(1/Math.hypot(f.x(),f.z()));var normal=along.left();
        var start=crossing?at.sub(normal.mul(28)):at;var end=at.add(normal.mul(28));
        var guide=at.add(normal.mul(crossing?9:14)).add(along.mul(crossing?-2.5:3));
        boolean reverse=(main.ordinal()+side.ordinal())%2==0;
        var branch=draw(p,side,reverse?end:start,guide,reverse?start:end);
        var submitted=commit(p,store,branch);
        if(submitted.junctions().size()!=1)throw new AssertionError("Expected one junction in the accepted preview: "+submitted.junctions().size());
        var preview=submitted.junctions().get(0);int arms=crossing?4:3;
        var fromDisk=GraphStorage.read(store.save(new CompoundTag()));
        for(var graph:List.of(store,fromDisk)){
            var hub=graph.spatial.hub(preview.node().id());
            if(hub==null||hub.cuts().size()!=arms||!hub.cuts().keySet().equals(preview.cuts().keySet())
                    ||hub.deck().isEmpty()||hub.turns().size()!=arms*(arms-1)||graph.spatial.incident(hub.node().id()).size()!=arms)
                throw new AssertionError("Committed or reloaded junction lost approaches, deck or turns");
        }
        if(preview.node().position().distance(at)>4.5)throw new AssertionError("Junction outside the selected crossing");
    }
    private MixedDrawingJunctionTests(){}
}
