package com.sora.splineroads.editor;

import com.sora.splineroads.editor.StreetZone.Lot;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;

import static net.minecraft.world.level.block.Blocks.*;

/** Contemporary detached houses. The surveyed rectangle includes the plot
 * perimeter, the genkan or gate, planted strips and the outdoor work area.
 * The original regional rows use their own, unchanged construction rules. */
final class ZoneHomes {
    private final Lot lot;
    private final Map<BlockPos,BlockState> out;
    private final int w,d,c,k,n,depth,cap;
    final boolean japan;
    final Block wall,trim,tile,glass;
    private final Block roofSlab;

    ZoneHomes(Lot lot,Map<BlockPos,BlockState> out,int palette){
        this.lot=lot;this.out=out;
        w=lot.width();d=lot.depth();c=w/2;k=lot.variant();n=lot.floors();
        cap=ZoneBuildings.roofHeight(lot)-4*n;
        japan=k<27;
        depth=Math.min(d-4,5);
        wall=switch(palette){
            case 0->SMOOTH_QUARTZ;
            case 1->SMOOTH_SANDSTONE;
            case 2->WHITE_CONCRETE;
            default->japan?WHITE_TERRACOTTA:CALCITE;
        };
        trim=japan?switch(palette){
            case 0->STRIPPED_SPRUCE_WOOD;case 1->DARK_OAK_PLANKS;
            case 2->POLISHED_ANDESITE;default->STRIPPED_OAK_WOOD;
        }:switch(palette){
            case 0->POLISHED_GRANITE;case 1->BRICKS;
            case 2->POLISHED_ANDESITE;default->RED_TERRACOTTA;
        };
        tile=switch(k){
            case 21,23->DEEPSLATE_TILES;
            case 22,26->DEEPSLATE_BRICKS;
            case 24,28,32->BRICKS;
            case 25,27,31->SMOOTH_QUARTZ;
            default->STONE_BRICKS;
        };
        roofSlab=switch(k){
            case 21,23->DEEPSLATE_TILE_SLAB;
            case 22,26->DEEPSLATE_BRICK_SLAB;
            case 24,28,32->BRICK_SLAB;
            case 25,27,31->SMOOTH_QUARTZ_SLAB;
            default->STONE_BRICK_SLAB;
        };
        glass=japan?LIGHT_GRAY_STAINED_GLASS:LIGHT_BLUE_STAINED_GLASS;
    }
    private boolean reverse(){return (k==23||k==24||k==26)&&w>=13;}
    private int side(int u){return reverse()?w-1-u:w==9?u+1:u;}

    /** Withdraw the facade around the car bay on one side and around
     * the smaller front garden on the other. Keep the return aisle and
     * both stair landings in the common ZoneBuildings core. */
    boolean room(int u,int v,int f){
        int s=side(u),x=Math.min(u,w-1-u);
        boolean upper=f>0;
        if(japan&&f==0&&s<=3&&v<depth)return false;
        return switch(k){
            case 21->x>0&&v<d-2&&v>=(upper?3:u<c?depth:1);
            case 22->x>0&&v<d-1&&v>=(upper?4:2)&&(!upper||u>=3);
            case 23->x>0&&v<d-1&&v>=(u<c?1:upper?3:depth)&&(!upper||u<=w-3);
            case 24->x>0&&v<d-1&&v>=(u<c?2:upper?1:depth);
            case 25->x>0&&v<d-1&&v>=(upper?4:1)&&(!upper||u<w-3);
            case 26->x>0&&v<d-2&&v>=(s<=c?depth:1);
            case 27->x>0&&v<d-1&&v>=(upper?4:2);
            case 28->u<w-1&&v<d-2&&v>=(u<c-1&&!upper?1:4)&&(!upper||u>=2);
            case 29->v<d-1&&(x<w/4||v>=depth)&&(!upper||v>=2);
            case 30->x>0&&v<d-1&&v>=(upper?depth:1)&&(!upper||u>=3);
            case 31->x>0&&v<d-1&&v>=(u>c+2?1:2+f)&&(!upper||u>=2);
            default->v<d-2&&v>=(u<c-1?3:upper?2:1)&&(!upper||x>0);
        };
    }

    Block band(int f){
        if(!japan)return f==0&&k!=27?trim:SMOOTH_QUARTZ;
        return k==22||k==26?tile:k==25?GRAY_CONCRETE:wall;
    }

    Block front(int u,int v,int axis,int h,int f,boolean corner){
        int a=Math.abs(u-c);
        // Entry is deliberately wider than the door. Where a wing steps
        // back, use a different glazing rhythm from the side windows.
        if(f==0&&a<=1&&v<=1)return japan?trim:h==1?RED_CONCRETE:trim;
        if(!japan&&k==31&&u>=c+2&&u<c+5&&v<=2)return glass;
        if(corner)return japan?(k==23||k==25?trim:wall):trim;
        if(h==0)return !japan&&f==0?POLISHED_ANDESITE:wall;
        if(japan){
            if(k==25&&v<=4&&u<c-1)return (u&1)==0?trim:glass;
            if(k==23&&u==c-1&&v<4)return glass;
            if(v<=depth&&axis==u){
                if(h==2&&k==26)return trim;
                return (u+f)%4<2?glass:wall;
            }
            return axis%5==2||axis%5==3&&h==2?glass:wall;
        }
        if(k==28&&u<c-1&&f==0)return h==2?wall:axis%3==0?trim:glass;
        if(k==30&&h==2&&v<=2)return trim;
        return axis%4==0?wall:glass;
    }

    private void put(int u,int y,int v,Block b){out.put(lot.pos(u,y,v),b.defaultBlockState());}
    private void shrub(int u,int v,Block b){
        out.put(lot.pos(u,0,v),b.defaultBlockState().setValue(LeavesBlock.PERSISTENT,true));
    }
    private static boolean rim(ZoneBuildings b,int u,int v,int f){
        return !b.inside(u-1,v,f)||!b.inside(u+1,v,f)||!b.inside(u,v-1,f)||!b.inside(u,v+1,f);
    }
    void finish(ZoneBuildings b){
        for(int u=0;u<w;u++)for(int v=0;v<d;v++){
            boolean base=b.inside(u,v,0);
            if(!base)yard(u,v);
            for(int f=1;f<n;f++){
                if(!b.inside(u,v,f-1)||b.inside(u,v,f))continue;
                // Exposed lower roofs form stepped terraces. Solid glass
                // guardrails keep their state without neighbour updates.
                if(rim(b,u,v,f-1)){
                    boolean pier=u==0||u==w-1||v==0||u%4==0;
                    put(u,f*4,v,pier?band(f):japan?WHITE_STAINED_GLASS:LIGHT_GRAY_STAINED_GLASS);
                }else put(u,f*4-1,v,japan?BIRCH_PLANKS:SMOOTH_STONE);
            }
            int top=n-1;
            if(b.inside(u,v,top))roof(u,v,rim(b,u,v,top));
            else if((k!=25&&k!=27&&k!=31)&&(b.inside(u-1,v,top)||b.inside(u+1,v,top)
                    ||b.inside(u,v-1,top)||b.inside(u,v+1,top)))put(u,n*4,v,roofSlab);
        }
    }
    private void yard(int u,int v){
        int s=side(u),a=Math.abs(u-c);
        boolean edge=u==0||u==w-1||v==d-1;
        if(japan){
            // Keep the three by five forecourt physically free at car height.
            // This is a private hardstanding, not a registered street stall.
            if(s>=1&&s<=3&&v<depth){
                put(u,-1,v,s==2&&k!=22&&k!=24?MOSS_BLOCK:SMOOTH_STONE);
                if(k==22||k==24)put(u,3,v,s==3||v==0?GRAY_CONCRETE:LIGHT_GRAY_STAINED_GLASS);
                return;
            }
            put(u,-1,v,v==0||a<=2?POLISHED_ANDESITE:MOSS_BLOCK);
            if(s==0&&(k==22||k==24)&&v<depth){
                if(v==0||v==depth-1)for(int y=0;y<3;y++)put(u,y,v,GRAY_CONCRETE);
                put(u,3,v,GRAY_CONCRETE);
            }else if(v==0&&a==2){
                put(u,0,v,trim);
                put(u,1,v,SEA_LANTERN);
                put(u,2,v,SMOOTH_STONE_SLAB);
            }else if(edge)put(u,0,v,v%4==0?POLISHED_ANDESITE:STONE_BRICKS);
            else if(v<2&&a>2||v==d-2&&u%3!=1)
                shrub(u,v,(u+v)%3==0?FLOWERING_AZALEA_LEAVES:AZALEA_LEAVES);
            // A low tiled hood over the entrance and two timber returns.
            if(v==0&&a<=2&&k!=25)put(u,3,v,roofSlab);
        }else{
            put(u,-1,v,v==d-1?MOSS_BLOCK:(u+v)%5==0?POLISHED_ANDESITE:SMOOTH_STONE);
            if((k==28||k==29||k==32)&&v==0&&a<=2){
                if(a==2)for(int y=0;y<3;y++)put(u,y,v,trim);
                put(u,3,v,roofSlab);
            }else if(v==0&&a>2&&u%3==1)shrub(u,v,FLOWERING_AZALEA_LEAVES);
            else if(edge&&v>=1)put(u,0,v,v==d-1?MOSS_BLOCK:BRICKS);
            else if(v==d-2&&u%2==0)put(u,0,v,HAY_BLOCK);
            if((k==27||k==30||k==31)&&v<=1&&a>=2&&u>0&&u<w-1){
                if((u==1||u==w-2||a==2)&&v==0)for(int y=0;y<3;y++)put(u,y,v,QUARTZ_PILLAR);
                put(u,3,v,SMOOTH_QUARTZ);
                if(n>1)put(u,4,v,v==0||u==1||u==w-2?LIGHT_GRAY_STAINED_GLASS:SMOOTH_QUARTZ_SLAB);
            }
        }
    }

    /** Half-block roof courses and distinct ridge axes. Rectangular plateau
     * roofs carry an equipment cabin or a domestic solar collector. */
    private void roof(int u,int v,boolean edge){
        int y=4*n,dx=Math.abs(u-c),dz=Math.abs(v-d/2),hi=2*cap-1;
        if(k==25||k==27||k==31){
            if(edge)put(u,y,v,roofSlab);
            if(k==25){
                if(dz<=1&&dx<=1){
                    put(u,y,v,GRAY_CONCRETE);
                    put(u,y+1,v,dx==0?LIGHT_BLUE_STAINED_GLASS:roofSlab);
                }
            }else if(k==27){
                if(dz==0&&dx<=1){
                    put(u,y,v,POLISHED_ANDESITE);
                    put(u,y+1,v,IRON_BLOCK);
                }else if(v==d/2-1&&dx<=1)put(u,y,v,BLUE_TERRACOTTA);
            }else if(dx<=1&&dz<=1){
                put(u,y,v,wall);put(u,y+1,v,u==c?glass:wall);put(u,y+2,v,roofSlab);
            }
            return;
        }
        int height=Math.max(1,hi-switch(k){
            case 21->dx;
            case 22,26->Math.max(dz,Math.max(0,dx-1));
            case 23->u<=c?dx:Math.max(2,hi-dx/2);
            case 24->u<=c+1?dx:Math.abs(u-(w-3))+2;
            case 28->u<2?dx:dz;
            case 29->dx<2?dz:Math.abs(dx-c+1)+2;
            case 30->dz;
            default->u>c+1?Math.abs(u-(w-3))+2:dx;
        });
        for(int h=0;h<(height-1)/2;h++)put(u,y+h,v,wall);
        put(u,y+(height-1)/2,v,height%2==0?tile:roofSlab);
    }
}
