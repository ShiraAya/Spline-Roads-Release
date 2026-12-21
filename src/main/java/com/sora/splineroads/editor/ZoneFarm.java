package com.sora.splineroads.editor;

import com.sora.splineroads.editor.StreetZone.Lot;
import com.sora.splineroads.editor.StreetZone.Use;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.SlabType;

import static net.minecraft.world.level.block.Blocks.*;

/** A lot is the whole farm, including the roadside dwelling. The preview
 * and construction use precisely the same stepped beds and headlands. */
public final class ZoneFarm {
    private ZoneFarm(){}
    public enum Tile { RIDGE, WATER, WHEAT, CARROT, POTATO, BEET }
    private static final Tile[] CROPS={Tile.WHEAT,Tile.CARROT,Tile.POTATO,Tile.BEET};

    public static boolean isFarm(Lot lot){return lot.use()==Use.FARM&&lot.variant()<100;}

    public static Lot house(Lot lot){
        int w=lot.width()<21?9:lot.width()<33?11:13;
        int d=lot.depth()<26?9:11;
        return new Lot(Use.FARM,lot.variant(),lot.seed(),w,d,1,lot.farmDoor()==null?lot.door():lot.farmDoor(),lot.facing(),
                List.of(),lot.station(),lot.side(),lot.angle(),List.of());
    }

    public static Map<BlockPos,BlockState> houseBlocks(Lot lot){
        return ZoneFarmhouse.blocks(house(lot));
    }

    // A full eight-neighbour border keeps diagonal headlands walkable and
    // separates irrigation from neighbouring lots, doors and foundations.
    private static boolean edge(Set<BlockPos> field,BlockPos p){
        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)
            if(!field.contains(p.offset(x,0,z)))return true;
        return false;
    }
    private static void wet(Set<BlockPos> watered,BlockPos p){
        for(int x=-4;x<=4;x++)for(int z=-4;z<=4;z++)watered.add(p.offset(x,0,z));
    }

    public static Map<BlockPos,Tile> field(Lot lot){
        var home=house(lot);
        var cells=new LinkedHashSet<>(lot.footprint());
        cells.removeAll(home.footprint());
        var crossing=lot.farmDoor()==null?Set.<BlockPos>of():ZoneMove.farmWalk(lot);
        var plan=new LinkedHashMap<BlockPos,Tile>();
        var watered=new HashSet<BlockPos>();
        double a=Math.toRadians(lot.angle()*.01),cs=StrictMath.cos(a),sn=StrictMath.sin(a);
        int fx=lot.facing().getStepX(),fz=lot.facing().getStepZ();
        int k=lot.variant(),seed=lot.seed();
        int span=9+Math.floorMod(seed,5),length=10+Math.floorMod(seed>>8,6);
        for(var p:cells){
            if(edge(cells,p)||crossing.contains(p.atY(0))){plan.put(p,Tile.RIDGE);continue;}
            int dx=p.getX()-lot.door().getX(),dz=p.getZ()-lot.door().getZ();
            int x=dz*fx-dx*fz,z=-dx*fx-dz*fz;
            int u=(int)Math.round(x*cs-z*sn),v=(int)Math.round(x*sn+z*cs);
            // Align cross paths with the rear of the house. Vary the
            // orientation of the furrows separately from the planting mix.
            int row=Math.floorDiv(v-home.depth(),length);
            int col=Math.floorDiv(u,span);
            if(lot.depth()>=20&&Math.floorMod(v-home.depth(),length)<2
                    ||lot.width()>=22&&Math.floorMod(u,span)<2){
                plan.put(p,Tile.RIDGE);
            }else if(Math.floorMod((k%2==0?u:v)+4,8)==0){
                plan.put(p,Tile.WATER);
                wet(watered,p);
            }else{
                plan.put(p,CROPS[Math.floorMod(seed+col*(k<2?1:3)+row*(k%2+1),4)]);
            }
        }
        // FarmBlock looks in a world-axis 9 x 9 square. A rotated channel
        // may end at a path or wall. Fill only those gaps, never cut a path.
        for(var entry:plan.entrySet()){
            var p=entry.getKey();
            if(entry.getValue()==Tile.RIDGE||watered.contains(p))continue;
            entry.setValue(Tile.WATER);
            wet(watered,p);
        }
        return plan;
    }

    static Map<BlockPos,BlockState> blocks(Lot lot){
        var out=houseBlocks(lot);
        var field=field(lot);
        var wet=FARMLAND.defaultBlockState().setValue(FarmBlock.MOISTURE,7);
        // The lower slab seals the bottom even above a cellar or partial
        // support. The top half contains real source water for the crops.
        var channel=STONE_BRICK_SLAB.defaultBlockState().setValue(SlabBlock.TYPE,SlabType.BOTTOM)
                .setValue(SlabBlock.WATERLOGGED,true);
        for(var entry:field.entrySet()){
            var p=entry.getKey();
            var t=entry.getValue();
            if(t==Tile.WATER)continue;
            if(t==Tile.RIDGE){
                int stripe=Math.floorMod(p.getX()*31+p.getZ()*17+lot.seed(),11);
                out.put(p,(stripe<2?COARSE_DIRT:PACKED_MUD).defaultBlockState());
                continue;
            }
            var crop=(CropBlock)switch(t){
                case WHEAT->WHEAT;
                case CARROT->CARROTS;
                case POTATO->POTATOES;
                case BEET->BEETROOTS;
                default->throw new IllegalStateException();
            };
            int phase=Math.floorMod(p.getX()*13+p.getZ()*7+lot.seed(),11);
            out.put(p,wet);
            out.put(p.above(),crop.getStateForAge(crop.getMaxAge()-(phase<3?1:0)));
        }
        // Install water last and remove it first during reverse replay.
        field.forEach((p,t)->{if(t==Tile.WATER)out.put(p,channel);});
        return out;
    }

    static boolean grew(BlockState old,BlockState now){
        if(old==now||old.getBlock()!=now.getBlock())return false;
        if(old.getBlock() instanceof CropBlock crop)
            return crop.getAge(now)>crop.getAge(old)&&now==crop.getStateForAge(crop.getAge(now));
        return old.is(FARMLAND)&&old.setValue(FarmBlock.MOISTURE,now.getValue(FarmBlock.MOISTURE))==now;
    }
}
