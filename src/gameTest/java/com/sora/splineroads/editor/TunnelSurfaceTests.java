package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.gametest.*;

@GameTestHolder("sr_surface_feedback") @PrefixGameTestTemplate(false)
public final class TunnelSurfaceTests {
    record Scene(UUID road,Map<BlockPos,BlockState> removed,Map<BlockPos,BlockState> kept,int x,int y,int z){}
    private static BlockPos axis(int x,int y,int z,int station){
        return new BlockPos(x+station,y,z+(int)Math.floor(.5+station*.16));
    }
    static Scene build(ServerPlayer p,int x,int y,int z,RoadGraph.Structure structure,boolean legacy){
        var level=p.serverLevel();var store=GraphStorage.in(level);
        for(int cx=(x-12)>>4;cx<=(x+48)>>4;cx++)for(int cz=(z-12)>>4;cz<=(z+21)>>4;cz++)level.getChunk(cx,cz);
        var base=JunctionWorldTests.street(p.getUUID(),x+.5,y,z+.5,x+44.5,y,z+7.5);
        var e=base.edge();var road=new RoadGraph.Segment(base.start(),base.end(),
                new RoadGraph.Edge(e.id(),e.owner(),e.start(),e.end(),e.out(),e.in(),e.profile(),6,structure));
        int shallow=(int)Math.ceil(RoadCut.portalTopHeight(structure,e.profile().width()/2,6,0));
        int bankRise=structure==RoadGraph.Structure.ARCH_TUNNEL?0:1;
        var brush=new BlockPos.MutableBlockPos();
        for(int dx=-8;dx<=49;dx++)for(int dz=-13;dz<=20;dz++){
            double offset=dz-dx*7d/44;
            int top=y+(dx<3?2:dx>=30?shallow+Math.min(4,(dx-28)/2):shallow);
            if(offset>e.profile().width()/2+RoadCut.WALL_WIDTH&&dx<30)top=y+shallow+(dx>=15?bankRise:0);
            for(int by=y-2;by<top;by++)
                level.setBlock(brush.set(x+dx,by,z+dz),(by==top-1?Blocks.GRASS_BLOCK:Blocks.DIRT).defaultBlockState(),2);
        }
        var flower=axis(x,y+shallow,z,14);var tall=axis(x,y+shallow,z,17);var trunk=axis(x,y+shallow,z,21);
        var removed=new LinkedHashMap<BlockPos,BlockState>();removed.put(flower,Blocks.DANDELION.defaultBlockState());
        for(int i=0;i<16;i++){
            var scattered=axis(x,y+shallow,z,9+i).offset(0,0,(i%3-1)*2);
            removed.put(scattered,(i%6==0?Blocks.ALLIUM:Blocks.GRASS).defaultBlockState());
        }
        removed.put(flower,Blocks.DANDELION.defaultBlockState());
        removed.put(tall,Blocks.TALL_GRASS.defaultBlockState());removed.put(tall.above(),Blocks.TALL_GRASS.defaultBlockState()
                .setValue(DoublePlantBlock.HALF,net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER));
        for(int dy=0;dy<4;dy++)removed.put(trunk.above(dy),Blocks.OAK_LOG.defaultBlockState());
        for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++)removed.put(trunk.offset(dx,4,dz),
                Blocks.OAK_LEAVES.defaultBlockState().setValue(LeavesBlock.DISTANCE,1+Math.abs(dx)+Math.abs(dz)));
        var kept=new LinkedHashMap<BlockPos,BlockState>();
        kept.put(axis(x,y+shallow+4,z,35),Blocks.POPPY.defaultBlockState()); // intact soil on a deeply buried span
        var bank=axis(x,y+shallow+bankRise,z,22).offset(0,0,10);
        for(int dy=0;dy<4;dy++)kept.put(bank.above(dy),Blocks.OAK_LOG.defaultBlockState());
        for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++)if(Math.abs(dx)+Math.abs(dz)<4){
            var leaf=Blocks.OAK_LEAVES.defaultBlockState().setValue(LeavesBlock.DISTANCE,1+Math.abs(dx)+Math.abs(dz));
            kept.put(bank.offset(dx,4,dz),leaf);
            if(Math.abs(dx)+Math.abs(dz)<=2)kept.put(bank.offset(dx,5,dz),leaf.setValue(LeavesBlock.DISTANCE,2+Math.abs(dx)+Math.abs(dz)));
        }
        kept.put(bank.offset(1,0,0),Blocks.CORNFLOWER.defaultBlockState());
        for(int i=0;i<11;i++)kept.put(axis(x,y+shallow+(i>=5?bankRise:0),z,10+i).offset(0,0,9+i%3),
                (i%3==0?Blocks.POPPY:Blocks.GRASS).defaultBlockState());
        removed.forEach((at,state)->level.setBlock(at,state,2));kept.forEach((at,state)->level.setBlock(at,state,2));
        var plan=EditorServer.candidate(p,store,SpatialRoads.Geometry.of(road));var c=plan.change();
        var deltas=c.next().positions();boolean hasRoof=c.after().get(0).edge().excavation().spans().stream().anyMatch(s->s.roof()&&s.from()<22&&s.to()>18);
        if(!hasRoof)throw new IllegalStateException("No covered bay in "+structure);
        for(var at:removed.keySet())if(!deltas.containsKey(at)||!deltas.get(at).after().block().isAir()||!level.getBlockState(at).equals(removed.get(at)))
            throw new IllegalStateException("Roof preview missed vegetation "+at+" in "+structure);
        if(kept.keySet().stream().anyMatch(deltas::containsKey))throw new IllegalStateException("Intact bank or buried crown was disturbed");
        if(structure==RoadGraph.Structure.TUNNEL){
            level.setBlock(flower,Blocks.POPPY.defaultBlockState(),2);
            boolean rejected=false;
            try{EditorServer.finish(p,plan,store,new CompoundTag());}
            catch(IllegalStateException stale){rejected=true;}
            if(!rejected||store.graph.segment(e.id())!=null||!level.getBlockState(flower).is(Blocks.POPPY))
                throw new IllegalStateException("A stale flower preview was committed");
            level.setBlock(flower,removed.get(flower),2);
            plan=EditorServer.candidate(p,store,SpatialRoads.Geometry.of(road));
        }
        if(legacy){
            var previous=new HashMap<UUID,List<TerrainEdits.Delta>>();
            c.next().entries().forEach((id,entries)->previous.put(id,entries.stream().filter(d->!removed.containsKey(d.pos())).toList()));
            var old=new EditHistory.Change(c.id(),c.before(),c.after(),c.previous(),new TerrainEdits.Ownership(previous),c.shared());
            EditorServer.applyChange(p,store,store.graph.revision(),old,plan.after());store.history.record(p.getUUID(),old);EditorServer.checkpoint(p,old);
        }else EditorServer.finish(p,plan,store,new CompoundTag());
        var boundary=ContinuousCollision.boundary(level,e.id());
        boolean meetsHighBank=boundary.stream().filter(f->f.side()==1&&f.material().equals("minecraft:grass_block"))
                .filter(f->f.a().x()>x+15&&f.a().x()<x+29)
                .anyMatch(f->Math.max(f.a().y(),Math.max(f.b().y(),f.c().y()))>=y+shallow+bankRise-.01);
        if(!meetsHighBank)throw new IllegalStateException("Roof edge fails to join the raised intact grass bank in "+structure);
        return new Scene(e.id(),removed,kept,x,y,z);
    }
    static void edit(ServerPlayer p,Scene scene){
        var level=p.serverLevel();var store=GraphStorage.in(level);
        var payload=new CompoundTag();payload.putString("Op","roadName");payload.putString("RoadName","Roof test");
        var selection=new ListTag();var row=new CompoundTag();row.putUUID("Id",scene.road());row.putLong("Version",store.graph.versionOf(scene.road()));selection.add(row);payload.put("Selected",selection);
        var change=EditorServer.changes(p,store,payload);var geometry=EditorServer.validateChange(p,store,change);
        change=TerrainEdits.prepare(p,store,change,geometry);
        if(!change.next().positions().keySet().containsAll(scene.removed().keySet()))throw new IllegalStateException("Old roof edit did not offer its remaining vegetation");
        EditorServer.applyChange(p,store,store.graph.revision(),change,geometry);store.history.record(p.getUUID(),change);EditorServer.checkpoint(p,change);
    }
    static void check(ServerPlayer p,Scene scene,boolean cleared){
        var level=p.serverLevel();
        scene.removed().forEach((at,state)->{if(cleared?!level.getBlockState(at).isAir():!level.getBlockState(at).equals(state))throw new IllegalStateException("Roof edit/undo mismatch at "+at);});
        scene.kept().forEach((at,state)->{if(!level.getBlockState(at).equals(state))throw new IllegalStateException("Roof edit damaged bank or buried vegetation at "+at);});
    }
    @GameTest(template="flat_plot",timeoutTicks=760)
    public static void exposedRoofGrowthBankAndLegacyEdit(GameTestHelper h){
        var level=h.getLevel();var anchor=h.absolutePos(new BlockPos(0,10,0)).offset(9100,0,-19000);
        var p=net.minecraftforge.common.util.FakePlayerFactory.get(level,new com.mojang.authlib.GameProfile(UUID.randomUUID(),"RoofSurvey"));
        verifyModes(p,anchor);
        h.succeed();
    }
    static void verifyModes(ServerPlayer p,BlockPos anchor){
        var store=GraphStorage.in(p.serverLevel());int n=0;
        for(var type:List.of(RoadGraph.Structure.AUTO,RoadGraph.Structure.EXCAVATION,RoadGraph.Structure.TUNNEL,RoadGraph.Structure.ARCH_TUNNEL)){
            var origin=anchor.offset(64*n++,0,0);p.moveTo(origin.getX(),origin.getY()+12,origin.getZ());
            boolean legacy=type==RoadGraph.Structure.AUTO;
            var scene=build(p,origin.getX(),origin.getY(),origin.getZ(),type,legacy);
            if(legacy){check(p,scene,false);edit(p,scene);}
            check(p,scene,true);
            var undo=store.history.pending(p.getUUID(),true);EditorServer.applyChange(p,store,store.graph.revision(),undo,EditorServer.validateChange(p,store,undo));
            store.history.applied(p.getUUID(),true);EditorServer.checkpoint(p,undo);check(p,scene,false);
        }
    }
    private TunnelSurfaceTests(){}
}
