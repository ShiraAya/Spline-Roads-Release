package com.sora.splineroads.editor;

import com.sora.splineroads.editor.StreetZone.Lot;
import com.sora.splineroads.editor.StreetZone.Use;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;

/** Rasterise the surveyed mass around the actual door. x and z below are
 * cardinal offsets to its right and into the house. u and v are coordinates
 * in the original plan. No world access or registry lookup in the survey. */
public final class ZoneAngle {
    private final Lot lot;
    private final int c, radius, stairX, stairZ;
    private final double sin, cos;

    private ZoneAngle(Lot lot){
        this.lot=lot;
        c=lot.width()/2;
        radius=c+lot.depth()+2;
        double radians=Math.toRadians(lot.angle()*.01);
        cos=StrictMath.cos(radians);
        sin=StrictMath.sin(radians);
        // Centre the 2 x 6 stair/return corridor in the rotated room. The
        // surrounding wall still fits inside an 11 x 11 plan at 45 degrees.
        double u=(lot.width()-1)*.5-c,v=(lot.depth()-1)*.5;
        stairX=(int)Math.floor(u*cos+v*sin+1);
        stairZ=Math.max(3,(int)Math.floor(v*cos-u*sin-1));
    }

    private int u(int x,int z){return c+(int)Math.round(x*cos-z*sin);}
    private int v(int x,int z){return (int)Math.round(x*sin+z*cos);}
    private BlockPos pos(int x,int y,int z){return lot.pos(c+x,y,z);}

    private boolean contains(int x,int z){
        if(z==0&&Math.abs(x)<=1)return true; // two solid jambs for the cardinal entry
        int u=u(x,z),v=v(x,z);
        return u>=0&&u<lot.width()&&v>=0&&v<lot.depth();
    }
    public static List<BlockPos> floor(Lot lot){
        var grid=new ZoneAngle(lot);
        var result=new ArrayList<BlockPos>(lot.width()*lot.depth());
        int extent=grid.c+1+(int)Math.ceil(lot.depth()*Math.abs(grid.sin));
        for(int x=-extent;x<=extent;x++)for(int z=-grid.c;z<=grid.c+lot.depth();z++)
            if(grid.contains(x,z))result.add(grid.pos(x,-1,z));
        return result;
    }
    /** Each flight rises four blocks along the direction opposite the door.
     * The adjacent return aisle is one block counterclockwise of the door. */
    public static BlockPos stair(Lot lot){
        if(lot.angle()==0)return lot.pos(lot.width()/2+1,0,(lot.depth()-4)/2);
        var grid=new ZoneAngle(lot);
        return grid.pos(grid.stairX,0,grid.stairZ);
    }

    public static Map<BlockPos,BlockState> rotate(Lot lot,Map<BlockPos,BlockState> prototype){
        return lot.angle()==0?prototype:new ZoneAngle(lot).raster(prototype);
    }

    /** One bit per storey. Trace walls from the resampled room boundary,
     * not from resampled wall blocks, which can leave gaps at corners.
     * Protect both landings, the return aisle, and a continuous entrance. */
    private void aisle(int[][] open,int[][] rooms,int x,int z,int mask){
        open[x+radius][z+radius]|=mask;
        for(int a=x-1;a<=x+1;a++)for(int b=z-1;b<=z+1;b++)
            if(contains(a,b))rooms[a+radius][b+radius]|=mask;
    }
    private Map<BlockPos,BlockState> raster(Map<BlockPos,BlockState> source){
        var template=new ZoneBuildings(lot);
        var out=new LinkedHashMap<BlockPos,BlockState>(source.size()*4/3+1);
        boolean garden=ZoneCivic.park(lot);
        int n=lot.floors(),rise=lot.variant()<100&&lot.use()==Use.FACTORY&&n==1?7:4;
        int size=radius*2+1;
        int[][] rooms=new int[size][size],open=new int[size][size];
        if(n>1)for(int x=stairX-1;x<=stairX;x++)for(int z=stairZ-1;z<=stairZ+4;z++)
            aisle(open,rooms,x,z,(1<<n)-1);
        int x=0;
        for(int z=1;!garden&&z<stairZ;z++){
            int to=(int)Math.round((double)stairX*z/(stairZ-1));
            while(true){
                aisle(open,rooms,x,z,1);
                if(x==to)break;
                x+=Integer.signum(to-x);
            }
        }
        // Keep paired doors where the second leaf has a level, unobstructed threshold.
        var other=pos(1,0,0);
        boolean pair=!contains(1,-1)&&contains(2,0)&&source.get(other)!=null
                &&source.get(other).getBlock() instanceof DoorBlock;
        if(pair)aisle(open,rooms,1,1,1);

        for(int i=1;i<size-1;i++)for(int j=1;j<size-1;j++){
            if(!contains(i-radius,j-radius))continue;
            int u=u(i-radius,j-radius),v=v(i-radius,j-radius);
            for(int f=0;f<n;f++)if(template.inside(u,v,f))rooms[i][j]|=1<<f;
        }
        var slab=(lot.variant()<100&&lot.use()==Use.HOME?Blocks.OAK_PLANKS:Blocks.SMOOTH_STONE).defaultBlockState();
        int height=ZoneBuildings.roofHeight(lot);
        boolean[][] sampled=new boolean[lot.width()][lot.depth()];
        for(int i=1;i<size-1;i++)for(int j=1;j<size-1;j++){
            int dx=i-radius,dz=j-radius;
            if(!contains(dx,dz))continue;
            int u=u(dx,dz),v=Math.max(0,v(dx,dz));
            sampled[u][v]=true;
            var dst=pos(dx,0,dz);
            var src=lot.pos(u,0,v);
            int interior=rooms[i][j];
            for(int a=i-1;a<=i+1;a++)for(int b=j-1;b<=j+1;b++)interior&=rooms[a][b];
            var base=source.get(src.below());
            out.put(dst.below(),base==null?slab:base);
            // The diagonally stepped jamb may be two projected columns
            // thick. Cut the opening through the entire wall, not its trim.
            boolean bay=template.loadingBay(u,v)||template.loadingBay(u,v-1);
            for(int f=0;f<n;f++){
                int bit=1<<f,y=f*rise;
                boolean room=(rooms[i][j]&bit)!=0,clear=(open[i][j]&bit)!=0;
                boolean edge=room&&!clear&&(interior&bit)==0;
                boolean side=!template.inside(u-1,v,f)||!template.inside(u+1,v,f);
                boolean end=!template.inside(u,v-1,f)||!template.inside(u,v+1,f);
                boolean original=template.inside(u,v,f);
                for(int h=0;h<rise;h++){
                    if(bay&&y+h<3)continue;
                    var value=source.get(src.above(y+h));
                    if(value!=null&&(value.getBlock() instanceof DoorBlock||value.getBlock() instanceof StairBlock))value=null;
                    if(h==rise-1){
                        if(edge&&(!original||!(side||end)))value=template.cornice(f).defaultBlockState();
                        else if(value==null&&(room||(rooms[i][j]&(bit<<1))!=0))value=slab;
                    }else if(edge){
                        if(value==null||!original||!(side||end))
                            value=template.facade(u,v,end?u:v,h,f,side&&end).defaultBlockState();
                    }else if(clear||room&&(!original||side||end))value=null;
                    if(value!=null)out.put(dst.above(y+h),value);
                }
            }
            for(int y=n*rise;y<height;y++){
                var state=source.get(src.above(y));
                if(state!=null)out.put(dst.above(y),state);
            }
        }
        // Thin roof details such as a one-column chimney may fall between
        // inverse samples. Forward-project only these missed roof columns.
        for(int u=0;u<lot.width();u++)for(int v=0;v<lot.depth();v++)if(!sampled[u][v]){
            int dx=(int)Math.round((u-c)*cos+v*sin);
            int dz=(int)Math.round(v*cos-(u-c)*sin);
            if(!contains(dx,dz))continue;
            for(int y=n*rise;y<height;y++){
                var state=source.get(lot.pos(u,y,v));
                if(state!=null)out.putIfAbsent(pos(dx,y,dz),state);
            }
        }
        if(garden){
            // A garden has an open arch, no paired door or enclosed lobby.
            for(int dz=0;dz<=1;dz++)for(int dx=-1;dx<=1;dx++)
                for(int h=0;h<3;h++)out.remove(pos(dx,h,dz));
            return out;
        }
        for(int k=0;k<=(pair?1:0);k++){
            var door=pos(k,0,0);
            out.put(door,source.get(door));
            out.put(door.above(),source.get(door.above()));
            out.put(door.above(2),Blocks.SEA_LANTERN.defaultBlockState());
        }
        if(n>1){
            var step=source.get(lot.pos(c+1,0,(lot.depth()-4)/2));
            for(int f=0;f<n-1;f++)for(int t=0;t<4;t++){
                out.remove(pos(stairX,4*f+3,stairZ+t));
                out.put(pos(stairX,4*f+t,stairZ+t),step);
            }
        }
        return out;
    }
}
