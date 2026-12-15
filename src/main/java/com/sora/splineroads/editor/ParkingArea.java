package com.sora.splineroads.editor;

import com.sora.splineroads.HandPaving;
import com.sora.splineroads.ParkingFloor;
import com.sora.splineroads.editor.ParkingLayout.Bounds;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

/** One level pad, with the original surface and any cleared grass journalled in the same edit. */
public final class ParkingArea {
    public record Survey(long fingerprint,long grass) {
        public Survey next(Survey part){return new Survey(fingerprint*31+part.fingerprint,grass+part.grass);}
    }
    private static final Set<Block> GROUND=Set.of(Blocks.GRASS_BLOCK,Blocks.DIRT,Blocks.COARSE_DIRT,Blocks.PODZOL,
        Blocks.STONE,Blocks.ANDESITE,Blocks.GRANITE,Blocks.DIORITE,Blocks.GRAVEL,Blocks.SAND,Blocks.RED_SAND,Blocks.SANDSTONE);

    private static boolean plant(BlockState state){
        return state.is(Blocks.GRASS)||state.is(Blocks.FERN)||state.is(Blocks.TALL_GRASS)||state.is(Blocks.LARGE_FERN);
    }

    // Restoring suspended, naturally generated sand would schedule a fall and destroy the original surface.
    static void checkSupport(Level level,BlockPos base,BlockState state){
        if(state.getBlock() instanceof FallingBlock && FallingBlock.isFree(level.getBlockState(base.below())))
            throw new IllegalArgumentException("沙砾或沙子下方悬空 · "+base.getX()+", "+base.getZ());
    }

    static void clearance(Level level,AABB box){
        var decor=level instanceof ServerLevel server?StreetDecorStore.server(server):StreetDecorStore.client(level);
        if(decor.overlaps(box))throw new IllegalArgumentException("范围内有既有设施");
        if(ContinuousCollision.decorationTop(level,box,box.minY)>box.minY ||
            ContinuousCollision.blockShapes(List.of(),level,box,null).iterator().hasNext())
            throw new IllegalArgumentException("范围内有道路或附属设施");
    }

    public static Survey inspect(Level level,Bounds lot,int y,boolean paving){
        return inspect(level,lot,y,paving,null);
    }
    static Survey inspect(Level level,Bounds lot,int y,boolean paving,Page capture){
        int x=lot.x(),z=lot.z(),endX=x+lot.width(),endZ=z+lot.depth();
        if(y<level.getMinBuildHeight()||y>=level.getMaxBuildHeight()-3||
            x< -29999984||z< -29999984||x>29999984-lot.width()||z>29999984-lot.depth())
            throw new IllegalArgumentException("超出世界范围");
        int grass=0;
        long hash=1;
        for(int i=x;i<endX;i++)for(int j=z;j<endZ;j++){
            var base=new BlockPos(i,y,j);
            if(!level.hasChunkAt(base)||!level.getWorldBorder().isWithinBounds(base))
                throw new IllegalArgumentException("请在世界边界和已加载区块内框选");
            var state=level.getBlockState(base);
            if(!paving){
                if(!(state.getBlock() instanceof ParkingFloor))throw new IllegalArgumentException("越出停车场地面，请先铺设地面");
                if(state.getValue(ParkingFloor.MARK)!=ParkingFloor.Mark.FREE)throw new IllegalArgumentException("与已有停车区重叠，请重新框选");
            }else if(!GROUND.contains(state.getBlock())){
                String why=state.isAir()||plant(state)?"地形有高差": "非自然地面或已有道路";
                throw new IllegalArgumentException(why+" · "+i+", "+j);
            }
            checkSupport(level,base,state);
            if(capture!=null)capture.states[capture.offset(i,j,0)]=state;
            hash=31*hash+Block.getId(state);
            for(int h=1;h<=3;h++){
                var above=level.getBlockState(base.above(h));
                if(above.isAir())continue;
                if(!paving||h>2||!plant(above))
                    throw new IllegalArgumentException("高差、积水或障碍 · "+i+", "+j);
                if(capture!=null)capture.states[capture.offset(i,j,h)]=above;
                grass++;
                hash=31*hash+Block.getId(above);
            }
        }
        clearance(level,new AABB(x,y,z,endX,y+4,endZ).deflate(1e-6));
        return new Survey(hash,grass);
    }

    private static Direction edge(int sign,Direction low){
        return sign==0?null:sign<0?low:low.getOpposite();
    }

    static void build(ServerPlayer player,GraphStorage store,CompoundTag msg){
        store.parking.start(player,msg);
    }

    /** Only immutable block states are handed to the worker. The owning thread checks the
     * border, support, overhead and road contacts while capturing a single chunk page. */
    static final class Page {
        final Bounds area;
        final int y;
        private final BlockState[] states;
        Page(Bounds area,int y){
            this.area=area;this.y=y;states=new BlockState[Math.toIntExact(area.area())*3];
        }
        private int offset(int x,int z,int h){return ((x-area.x())*area.depth()+z-area.z())*3+h;}
        TerrainEdits.State before(int x,int z,int h){
            var state=states[offset(x,z,h)];
            return state==null?TerrainEdits.AIR:new TerrainEdits.State(state,null);
        }
    }

    static List<TerrainEdits.Delta> edits(Page source,ParkingLayout lot,BlockState floor,boolean stops){
        var page=source.area;int y=source.y;
        var edits=new ArrayList<TerrainEdits.Delta>();
        for(int x=page.x();x<page.x()+page.width();x++)for(int z=page.z();z<page.z()+page.depth();z++){
            var base=new BlockPos(x,y,z);
            if(lot==null){
                edits.add(new TerrainEdits.Delta(base,source.before(x,z,0),new TerrainEdits.State(floor,null)));
                for(int h=1;h<=2;h++){
                    var pos=base.above(h);
                    var before=source.before(x,z,h);
                    if(before!=TerrainEdits.AIR)edits.add(new TerrainEdits.Delta(pos,before,TerrainEdits.AIR));
                }
                continue;
            }
            int dx=x-lot.x(),dz=z-lot.z();
            if(dx<0||dz<0||dx>=lot.widthX()||dz>=lot.widthZ())continue;
            var cell=lot.cell(lot.alongX()?dx:dz,lot.alongX()?dz:dx);
            Direction left=lot.alongX()?Direction.WEST:Direction.NORTH;
            Direction near=lot.alongX()?Direction.NORTH:Direction.WEST;
            var before=source.before(x,z,0);
            var mark=ParkingFloor.Mark.of(edge(cell.side(),left),edge(cell.back(),near));
            edits.add(new TerrainEdits.Delta(base,before,new TerrainEdits.State(before.block().setValue(ParkingFloor.MARK,mark),null)));
            if(stops&&cell.stop()!=ParkingLayout.Stop.NONE){
                var pos=base.above();
                var stop=new TerrainEdits.State(HandPaving.stop(cell.stop(),left),null);
                edits.add(new TerrainEdits.Delta(pos,source.before(x,z,1),stop));
            }
        }
        return edits;
    }

    /** Recognize the persisted painted blocks without changing the format of previous history entries. */
    static String checkHistory(ServerLevel level,EditHistory.Change change,boolean undo){
        var edits=(undo?change.previous():change.next()).entries().get(change.id());
        if(edits==null)return "植树";
        String label=null;
        for(var edit:edits){
            var state=edit.after().block();
            if(HandPaving.marked(state)){label="停车场";break;}
            if(state.getBlock() instanceof ParkingFloor){
                label=state.getValue(ParkingFloor.MARK)==ParkingFloor.Mark.FREE?"停车场地面":"停车区";
                break;
            }
        }
        if(label==null)return "植树";
        // Only the edit's own stops or original grass can occupy the clearance volume.
        // AreaPlanting.apply compares their exact states before writing the transaction.
        var aboveEdits=new HashSet<BlockPos>();
        for(var edit:edits)if(edit.after().equals(TerrainEdits.AIR)||HandPaving.isStop(edit.after().block()))
            aboveEdits.add(edit.pos());
        AABB box=null;
        for(var edit:edits){
            if(aboveEdits.contains(edit.pos()))continue;
            var pos=edit.pos();
            if(!level.hasChunkAt(pos))throw new IllegalArgumentException("停车场区块未加载");
            checkSupport(level,pos,edit.before().block());
            for(int h=1;h<=3;h++){
                var above=pos.above(h);
                if(!level.isEmptyBlock(above) && !aboveEdits.contains(above))throw new IllegalArgumentException("停车场上方已变化："+pos.toShortString());
            }
            box=box==null?new AABB(pos):box.minmax(new AABB(pos));
        }
        clearance(level,box.expandTowards(0,3,0).deflate(1e-6));
        return label;
    }
    private ParkingArea(){}
}
