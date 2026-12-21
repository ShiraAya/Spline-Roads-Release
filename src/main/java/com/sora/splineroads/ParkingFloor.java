package com.sora.splineroads;

import com.sora.splineroads.editor.SurfaceDecorations;
import java.util.Locale;
import net.minecraft.core.Direction;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.EnumProperty;

/** Material and parking-zone occupancy live in the surface itself, independent of undo retention. */
public final class ParkingFloor extends Block {
    // Existing block states keep their names. For other finishes the pad
    // record stores the registry key once, independently of chunk pages.
    public enum Finish implements StringRepresentable {
        ASPHALT,SMOOTH_STONE,STONE_BRICKS,BRICKS,POLISHED_ANDESITE,POLISHED_GRANITE,POLISHED_DIORITE,
        STONE,ANDESITE,GRANITE,DIORITE,DEEPSLATE_TILES,POLISHED_DEEPSLATE,DEEPSLATE_BRICKS,BLACKSTONE,
        POLISHED_BLACKSTONE,POLISHED_BLACKSTONE_BRICKS,COBBLESTONE,TERRACOTTA,
        WHITE_CONCRETE,ORANGE_CONCRETE,MAGENTA_CONCRETE,LIGHT_BLUE_CONCRETE,YELLOW_CONCRETE,LIME_CONCRETE,
        PINK_CONCRETE,GRAY_CONCRETE,LIGHT_GRAY_CONCRETE,CYAN_CONCRETE,PURPLE_CONCRETE,BLUE_CONCRETE,
        BROWN_CONCRETE,GREEN_CONCRETE,RED_CONCRETE,BLACK_CONCRETE,CUSTOM;
        public String getSerializedName(){return name().toLowerCase(Locale.ROOT);}
        public String id(){
            if(this==CUSTOM)throw new IllegalStateException("自选材质保存在停车场记录中");
            return this==ASPHALT?"splineroads:road_block":"minecraft:"+getSerializedName();}
        public static Finish parse(String id){
            if(SurfaceDecorations.registered(id)){
                var block=SurfaceDecorations.block(id);
                for(var f:values())if(f!=CUSTOM&&SurfaceDecorations.block(f.id())==block)return f;
                return CUSTOM;
            }
            throw new IllegalArgumentException("请手持方块或输入已注册的方块名");
        }
    }
    public enum Mark implements StringRepresentable {
        FREE,ZONE,NORTH,EAST,SOUTH,WEST,NE,SE,SW,NW;
        public String getSerializedName(){return name().toLowerCase(Locale.ROOT);}
        public static Mark of(Direction side,Direction back){
            if(side==null&&back==null)return ZONE;
            boolean corner=side!=null&&back!=null;
            Direction face=side==null||corner&&side.getClockWise()!=back?back:side;
            return switch(face){
                case NORTH -> corner?NE:NORTH;
                case EAST -> corner?SE:EAST;
                case SOUTH -> corner?SW:SOUTH;
                case WEST -> corner?NW:WEST;
                default -> throw new IllegalArgumentException("Vertical parking stripe");
            };
        }
    }
    public static final EnumProperty<Finish> FINISH=EnumProperty.create("finish",Finish.class);
    public static final EnumProperty<Mark> MARK=EnumProperty.create("mark",Mark.class);
    ParkingFloor(){super(Properties.ofFullCopy(Blocks.STONE).strength(1.8f,6f).noLootTable());}
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder){
        builder.add(FINISH,MARK);
    }
}
