package com.sora.splineroads.editor;

import com.mojang.authlib.GameProfile;
import com.sora.splineroads.graph.Point3;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.gametest.*;

@GameTestHolder("splineroads") @PrefixGameTestTemplate(false)
public final class AreaPlantingTests {
    @GameTest(template="flat_plot",timeoutTicks=300)
    public static void concavePlantingUndoRedo(GameTestHelper helper){
        var level=helper.getLevel();var p=FakePlayerFactory.get(level,new GameProfile(UUID.randomUUID(),"TreeArea"));
        var base=helper.absolutePos(BlockPos.ZERO).offset(9400,12,5800);
        var vertices=new ListTag();var points=new ArrayList<Point3>();
        for(int[] offset:new int[][]{{0,0},{32,0},{32,16},{16,16},{16,32},{0,32}}){
            var point=new Point3(base.getX()+offset[0],base.getY(),base.getZ()+offset[1]);points.add(point);vertices.add(GraphStorage.point(point));
        }
        var path=AreaPlanting.boundary(points);
        for(int dx=-16;dx<=48;dx+=8)for(int dz=-16;dz<=48;dz+=8)level.getChunkAt(base.offset(dx,0,dz));
        for(int dx=0;dx<32;dx++)for(int dz=0;dz<32;dz++)
            level.setBlock(base.offset(dx,0,dz),(dx<4?Blocks.STONE:Blocks.GRASS_BLOCK).defaultBlockState(),2);
        var msg=new CompoundTag();msg.put("Vertices",vertices);msg.putString("Species","BIRCH");
        p.moveTo(base.getX(),base.getY()+1,base.getZ());var store=GraphStorage.in(level);
        for(double invalid:new double[]{Double.NaN,Double.POSITIVE_INFINITY,-1,0,.009,100.01}){
            msg.putDouble("TreesPer100",invalid);
            try{AreaPlanting.plant(p,store,msg);throw new AssertionError("Accepted invalid density "+invalid);}
            catch(IllegalArgumentException expected){if(!expected.getMessage().contains("密度"))throw expected;}
        }
        // 640 plantable square metres after excluding stone. 0.625 trees per 100 m² requests four trees.
        msg.putDouble("TreesPer100",.625);
        int count=AreaPlanting.plant(p,store,msg);
        if(count!=4)throw new AssertionError("Fractional density should plant 4 trees: "+count);
        var book=new EditHistory();book.read(store.history.save());var undo=book.pending(p.getUUID(),true);
        if(!AreaPlanting.isBlockEdit(undo)||store.terrain.containsKey(undo.id()))throw new AssertionError("Unexpected tree ownership");
        var edits=undo.deltas();long bases=edits.stream().filter(e->e.pos().getY()==base.getY()+1&&e.before().block().is(Blocks.BIRCH_LOG)).count();
        if(bases!=count)throw new AssertionError("Species or tree count mismatch");
        for(var edit:edits){
            if(!path.contains(edit.pos().getX()+.5,edit.pos().getZ()+.5))throw new AssertionError("Tree extends outside polygon");
            if(edit.pos().getY()==base.getY()+1&&edit.before().block().is(Blocks.BIRCH_LOG)&&edit.pos().getX()<base.getX()+4)throw new AssertionError("Root on stone");
        }
        // An external edit at the end of the verified list must block the whole operation, including its first cell.
        var changed=edits.get(edits.size()-1);
        level.setBlock(changed.pos(),Blocks.GLASS.defaultBlockState(),2);
        try{AreaPlanting.apply(p,store,undo);throw new AssertionError("Undo overwrote another player's glass");}
        catch(IllegalStateException expected){
            if(!expected.getMessage().contains("方块已改变"))throw expected;
        }
        if(!level.getBlockState(changed.pos()).is(Blocks.GLASS)||!TerrainEdits.State.raw(level,edits.get(0).pos()).equals(edits.get(0).before()))
            throw new AssertionError("Conflicting undo must be atomic");
        changed.before().install(level,changed.pos());
        AreaPlanting.apply(p,store,undo);store.history.applied(p.getUUID(),true);EditorServer.checkpoint(p,undo);
        for(var d:edits)if(!TerrainEdits.State.raw(level,d.pos()).equals(d.after()))throw new AssertionError("Incomplete undo");
        var redo=store.history.pending(p.getUUID(),false);AreaPlanting.apply(p,store,redo);store.history.applied(p.getUUID(),false);EditorServer.checkpoint(p,redo);
        for(var d:edits)if(!TerrainEdits.State.raw(level,d.pos()).equals(d.before()))throw new AssertionError("Redo changed the random layout");
        helper.succeed();
    }
}
