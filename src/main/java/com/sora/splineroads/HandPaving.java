package com.sora.splineroads;

import com.sora.splineroads.editor.ParkingLayout.Stop;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockBehaviour;

public final class HandPaving {
    private static final java.util.function.Supplier<Block> ASPHALT=SplineRoads.add(net.minecraft.core.registries.BuiltInRegistries.BLOCK,"road_block",()->new Block(BlockBehaviour.Properties.ofFullCopy(Blocks.STONE).strength(1.8f,6f)));
    private static final java.util.function.Supplier<SlabBlock> SLAB=SplineRoads.add(net.minecraft.core.registries.BuiltInRegistries.BLOCK,"road_slab",()->new SlabBlock(BlockBehaviour.Properties.ofFullCopy(Blocks.STONE).strength(1.8f,6f)));
    private static final java.util.function.Supplier<Block> STRIPE=SplineRoads.add(net.minecraft.core.registries.BuiltInRegistries.BLOCK,"parking_stripe",Stripe::new);

    private static final class Stripe extends HorizontalDirectionalBlock {
        static final BooleanProperty CORNER=BooleanProperty.create("corner");
        private static final com.mojang.serialization.MapCodec<Stripe> CODEC = simpleCodec(Stripe::new);
        @Override protected com.mojang.serialization.MapCodec<Stripe> codec(){return CODEC;}
        private Stripe(BlockBehaviour.Properties properties){super(properties);}
        Stripe(){this(BlockBehaviour.Properties.ofFullCopy(ASPHALT.get()).dropsLike(ASPHALT.get()));}
        @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder){
            builder.add(FACING,CORNER);
        }
    }

    private static final java.util.function.Supplier<Block> FLOOR=SplineRoads.add(net.minecraft.core.registries.BuiltInRegistries.BLOCK,"parking_floor",ParkingFloor::new);
    public static BlockState floor(ParkingFloor.Finish material){
        return FLOOR.get().defaultBlockState().setValue(ParkingFloor.FINISH,material).setValue(ParkingFloor.MARK,ParkingFloor.Mark.FREE);
    }
    // Legacy 16.3 lots keep their original block states and history.
    public static boolean marked(BlockState state){return state.is(STRIPE.get());}

    private static final java.util.function.Supplier<Block> STOP=SplineRoads.add(net.minecraft.core.registries.BuiltInRegistries.BLOCK,"parking_stop",WheelStop::new);

    /** A single low, non-colliding beam. Pieces never extend into another tile. */
    private static final class WheelStop extends HorizontalDirectionalBlock {
        static final IntegerProperty PART=IntegerProperty.create("part",0,2);
        private static final com.mojang.serialization.MapCodec<WheelStop> CODEC = simpleCodec(WheelStop::new);
        @Override protected com.mojang.serialization.MapCodec<WheelStop> codec(){return CODEC;}
        private WheelStop(BlockBehaviour.Properties properties){super(properties);}
        WheelStop(){this(BlockBehaviour.Properties.ofFullCopy(Blocks.STONE).noCollission().noOcclusion().noLootTable());}
        @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder){
            builder.add(FACING,PART);
        }
        @Override public VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context){
            int inset=switch(state.getValue(PART)){case 1->11;case 2->3;default->0;};
            return switch(state.getValue(FACING)){
                case WEST -> box(inset,0,6,16,2.5,10);
                case EAST -> box(0,0,6,16-inset,2.5,10);
                case NORTH -> box(6,0,inset,10,2.5,16);
                default -> box(6,0,0,10,2.5,16-inset);
            };
        }
        @Override public BlockState updateShape(BlockState state,Direction side,BlockState neighbor,LevelAccessor level,BlockPos pos,BlockPos other){
            if(side==Direction.DOWN&&!neighbor.isFaceSturdy(level,other,Direction.UP))return Blocks.AIR.defaultBlockState();
            return super.updateShape(state,side,neighbor,level,pos,other);
        }
    }
    public static BlockState stop(Stop piece,Direction left){
        int part=switch(piece){
            case CENTRE -> 0;
            case LEFT_CAP,RIGHT_CAP -> 1;
            case LEFT_HALF,RIGHT_HALF -> 2;
            case NONE -> throw new IllegalArgumentException("Empty stop piece");
        };
        Direction facing=piece==Stop.RIGHT_CAP||piece==Stop.RIGHT_HALF?left.getOpposite():left;
        return STOP.get().defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING,facing).setValue(WheelStop.PART,part);
    }
    public static boolean isStop(BlockState state){return state.is(STOP.get());}

    private static final java.util.function.Supplier<Item> BLOCK_ITEM=SplineRoads.add(net.minecraft.core.registries.BuiltInRegistries.ITEM,"road_block",()->new BlockItem(ASPHALT.get(),new Item.Properties()));
    private static final java.util.function.Supplier<Item> SLAB_ITEM=SplineRoads.add(net.minecraft.core.registries.BuiltInRegistries.ITEM,"road_slab",()->new BlockItem(SLAB.get(),new Item.Properties()));
    static void register(){
        net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents.modifyEntriesEvent(CreativeModeTabs.BUILDING_BLOCKS)
            .register(HandPaving::contents);
    }
    static void contents(CreativeModeTab.Output output){output.accept(BLOCK_ITEM.get());output.accept(SLAB_ITEM.get());}
    private HandPaving(){}
}
