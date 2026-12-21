package com.sora.splineroads;

import java.util.Arrays;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.level.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.entity.*;
import net.minecraft.world.level.block.state.*;
import net.minecraft.world.phys.shapes.*;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.*;

/** Native chunk blocks, with the sampled surface stored once when the road is built. */
public final class RoadCollisionBlocks {
    private static final DeferredRegister<Block> BLOCKS=DeferredRegister.create(net.minecraft.core.registries.BuiltInRegistries.BLOCK,SplineRoads.ID);
    private static final DeferredRegister<BlockEntityType<?>> ENTITIES=DeferredRegister.create(net.minecraft.core.registries.BuiltInRegistries.BLOCK_ENTITY_TYPE,SplineRoads.ID);
    public static final java.util.function.Supplier<Block> FLAT=BLOCKS.register("deck_plate",()->new Plate(false));
    public static final java.util.function.Supplier<Block> SHAPED=BLOCKS.register("deck_shape",Shaped::new);
    public static final java.util.function.Supplier<Block> DRY_LINING=BLOCKS.register("dry_lining",DryLining::new);
    // The visible wall is a continuous mesh. Seal just the wet/dry interface in vanilla fluid simulation.
    private interface Dry extends LiquidBlockContainer {
        @Override default boolean canPlaceLiquid(net.minecraft.world.entity.player.Player player,BlockGetter level,BlockPos pos,BlockState state,net.minecraft.world.level.material.Fluid fluid){return false;}
        @Override default boolean placeLiquid(LevelAccessor level,BlockPos pos,BlockState state,net.minecraft.world.level.material.FluidState fluid){return false;}
    }
    private static final class DryLining extends Block implements Dry {
        DryLining(){super(BlockBehaviour.Properties.of().noCollission().noOcclusion().noLootTable().replaceable());}
        @Override public VoxelShape getShape(BlockState state,BlockGetter view,BlockPos pos,CollisionContext context){return Shapes.empty();}
        @Override public RenderShape getRenderShape(BlockState state){return RenderShape.INVISIBLE;}
    }
    public static final java.util.function.Supplier<BlockEntityType<Cell>> TYPE=ENTITIES.register("deck_shape",()->BlockEntityType.Builder.of(Cell::new,SHAPED.get()).build(null));
    public static final net.minecraft.world.level.block.state.properties.IntegerProperty SLICE=net.minecraft.world.level.block.state.properties.IntegerProperty.create("slice",0,20);
    private static final VoxelShape[] FLATS=new VoxelShape[21];
    static {
        for(int i=0;i<FLATS.length;i++){
            double top=i<16?(i+1)/16d:1+(i-15)/16d;
            FLATS[i]=Shapes.box(0,Math.max(0,top-.35),0,1,Math.min(1,top),1);
        }
    }
    public static BlockState flatSection(int lower,int upper){
        for(int i=0;i<FLATS.length;i++){
            var b=FLATS[i].bounds();
            if(Math.round(b.minY*4096)==lower&&Math.round(b.maxY*4096)==upper)return FLAT.get().defaultBlockState().setValue(SLICE,i);
        }
        return null;
    }
    static void register(IEventBus bus){BLOCKS.register(bus);ENTITIES.register(bus);}
    public static boolean isDeck(BlockState state){return state.getBlock() instanceof Plate;}
    public static BlockState terrain(BlockGetter view,BlockPos pos){
        var state=view.getBlockState(pos);return isDeck(state)?Blocks.AIR.defaultBlockState():state;
    }
    private static class Plate extends Block implements Dry {
        private final boolean shaped;
        Plate(boolean shaped){super(BlockBehaviour.Properties.of().strength(-1,3600000).noLootTable().noOcclusion().dynamicShape());this.shaped=shaped;}
        @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder){builder.add(SLICE);}
        @Override public RenderShape getRenderShape(BlockState state){return RenderShape.INVISIBLE;}
        @Override public VoxelShape getShape(BlockState state,BlockGetter view,BlockPos pos,CollisionContext context){
            if(!shaped)return com.sora.splineroads.editor.ContinuousCollision.sidewalk(view,pos,FLATS[state.getValue(SLICE)]);
            if(view.getBlockState(pos).getBlock()==this&&view.getBlockEntity(pos) instanceof Cell cell)
                return com.sora.splineroads.editor.ContinuousCollision.sidewalk(view,pos,cell.collision());
            return view instanceof Level level?com.sora.splineroads.editor.ContinuousCollision.vehicleCell(level,pos):Shapes.empty();
        }
        @Override public VoxelShape getCollisionShape(BlockState state,BlockGetter view,BlockPos pos,CollisionContext context){return getShape(state,view,pos,context);}
        @Override public VoxelShape getOcclusionShape(BlockState state,BlockGetter view,BlockPos pos){return Shapes.empty();}
        @Override public boolean propagatesSkylightDown(BlockState state,BlockGetter view,BlockPos pos){return true;}
    }
    private static final class Shaped extends Plate implements EntityBlock {
        Shaped(){super(true);}
        @Override public BlockEntity newBlockEntity(BlockPos pos,BlockState state){return new Cell(pos,state);}
    }
    private static final class DeckShape extends ArrayVoxelShape {
        private static final int UNIT=4096, STEP=UNIT/8;
        private static final double[] HORIZONTAL={0,.125,.25,.375,.5,.625,.75,.875,1};

        private final double[] tops;
        private DeckShape(BitSetDiscreteVoxelShape cells,double[] heights,double[] tops){
            super(cells,HORIZONTAL,heights,HORIZONTAL);this.tops=tops;
        }
        @Override public double max(net.minecraft.core.Direction.Axis axis,double first,double second){
            if(axis!=net.minecraft.core.Direction.Axis.Y)return super.max(axis,first,second);
            // Vanilla's forward/backward axes for Y are Z and X, respectively.
            if(!(first>=0&&first<1&&second>=0&&second<1))return Double.NEGATIVE_INFINITY;
            return tops[(int)(first*8)*8+(int)(second*8)];
        }
        private static VoxelShape box(int[] boxes,int i){
            return Shapes.box(boxes[i]/(double)UNIT,boxes[i+1]/(double)UNIT,boxes[i+2]/(double)UNIT,
                    boxes[i+3]/(double)UNIT,boxes[i+4]/(double)UNIT,boxes[i+5]/(double)UNIT);
        }
        private static boolean horizontal(int value){return value>=0&&value<=UNIT&&value%STEP==0;}
        static VoxelShape decode(int[] boxes){
            int count=boxes.length/6;
            if(count==0)return Shapes.empty();
            if(count==1)return box(boxes,0);
            var levels=new int[count*2];
            for(int n=0;n<count;n++){
                int i=n*6;
                if(!horizontal(boxes[i])||!horizontal(boxes[i+2])||!horizontal(boxes[i+3])||!horizontal(boxes[i+5])||
                        boxes[i+1]<0||boxes[i+4]>UNIT||boxes[i]>=boxes[i+3]||boxes[i+1]>=boxes[i+4]||boxes[i+2]>=boxes[i+5]){
                    // Retain support for externally edited or older boxes outside the baker's eighth-block grid.
                    var shape=Shapes.empty();
                    for(int j=0;j<count;j++)shape=Shapes.joinUnoptimized(shape,box(boxes,j*6),BooleanOp.OR);
                    return shape.optimize();
                }
                levels[n*2]=boxes[i+1];levels[n*2+1]=boxes[i+4];
            }
            Arrays.sort(levels);
            int unique=1;
            for(int i=1;i<levels.length;i++)if(levels[i]!=levels[unique-1])levels[unique++]=levels[i];
            var heights=new double[unique];
            for(int i=0;i<unique;i++)heights[i]=levels[i]/(double)UNIT;
            var cells=new BitSetDiscreteVoxelShape(8,unique-1,8);
            var tops=new double[64];Arrays.fill(tops,Double.NEGATIVE_INFINITY);
            for(int i=0;i+5<boxes.length;i+=6){
                int bottom=Arrays.binarySearch(levels,0,unique,boxes[i+1]),top=Arrays.binarySearch(levels,0,unique,boxes[i+4]);
                for(int x=boxes[i]/STEP;x<boxes[i+3]/STEP;x++)for(int z=boxes[i+2]/STEP;z<boxes[i+5]/STEP;z++){
                    tops[z*8+x]=Math.max(tops[z*8+x],heights[top]);
                    for(int y=bottom;y<top;y++)cells.fill(x,y,z);
                }
            }
            return new DeckShape(cells,heights,tops);
        }
    }
    /** Native shaped deck, identified at the caller's existing chunk read. */
    public static VoxelShape shapedCell(Level level,BlockPos pos){
        return level.getBlockEntity(pos) instanceof Cell cell?com.sora.splineroads.editor.ContinuousCollision.sidewalk(level,pos,cell.collision()):
                com.sora.splineroads.editor.ContinuousCollision.vehicleProbeCell(level,pos);
    }
    public static VoxelShape preparedShape(int[] boxes){return DeckShape.decode(boxes);}
    public static final class Cell extends BlockEntity{
        private volatile int[] boxes=new int[0];
        private volatile VoxelShape shape=Shapes.empty();
        Cell(BlockPos pos,BlockState state){super(TYPE.get(),pos,state);}
        @Override public synchronized void loadAdditional(CompoundTag tag,net.minecraft.core.HolderLookup.Provider registries){
            super.loadAdditional(tag,registries);
            var data=tag.getIntArray("Boxes");
            if(!Arrays.equals(data,boxes)){
                boxes=data.clone();shape=preparedShape(boxes);
            }
        }
        private VoxelShape collision(){return shape;}
        @Override protected void saveAdditional(CompoundTag tag,net.minecraft.core.HolderLookup.Provider registries){super.saveAdditional(tag,registries);tag.putIntArray("Boxes",boxes.clone());}
        @Override public CompoundTag getUpdateTag(net.minecraft.core.HolderLookup.Provider registries){return saveWithoutMetadata(registries);}
        @Override public ClientboundBlockEntityDataPacket getUpdatePacket(){return ClientboundBlockEntityDataPacket.create(this);}
    }
    private RoadCollisionBlocks(){}
}
