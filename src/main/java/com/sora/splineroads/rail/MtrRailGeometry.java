package com.sora.splineroads.rail;

import java.lang.reflect.Field;
import net.minecraft.world.phys.AABB;
import org.mtr.core.data.RailMath;
import org.mtr.libraries.it.unimi.dsi.fastutil.doubles.DoubleDoubleImmutablePair;

/** Loaded only by native MTR adapters. The first 4.0.0 betas expose fewer
 * RailMath members. Resolve capabilities once and keep newer calls isolated. */
public final class MtrRailGeometry {
    private MtrRailGeometry(){}
    private static final boolean HAS_BOUNDS=hasBounds();
    private static final boolean HAS_RADII=hasRadii();

    private static boolean hasBounds(){
        try{
            for(String name:new String[]{"minX","minY","minZ","maxX","maxY","maxZ"})
                if(RailMath.class.getField(name).getType()!=long.class)return false;
            return true;
        }catch(NoSuchFieldException e){return false;}
    }
    private static boolean hasRadii(){
        try{return RailMath.class.getMethod("getHorizontalRadii").getReturnType()==DoubleDoubleImmutablePair.class;}
        catch(NoSuchMethodException e){return false;}
    }

    private static final class NativeBounds {
        static AABB box(RailMath m){
            return new AABB(m.minX,m.minY,m.minZ,m.maxX,m.maxY,m.maxZ);
        }
        static boolean overlaps(RailMath m,int x0,int x1,int y0,int y1,int z0,int z1){
            return m.maxX>=x0-1&&m.minX<=x1+1&&m.maxZ>=z0-1&&m.minZ<=z1+1&&m.maxY>=y0-3&&m.minY<=y1+1;
        }
    }
    // RailMath parametrises the horizontal path by distance. Every sample is
    // within half the arc length of the midpoint in XZ. Leave Y unconstrained
    // for non-monotonic cable profiles. The exact per-sample test follows.
    public static AABB bounds(RailMath m){
        if(HAS_BOUNDS)return NativeBounds.box(m);
        double half=m.getLength()*.5,r=half+1;
        var mid=m.getPosition(half,false);
        return new AABB(mid.x()-r,Integer.MIN_VALUE,mid.z()-r,mid.x()+r,Integer.MAX_VALUE,mid.z()+r);
    }
    public static boolean overlaps(RailMath m,int x0,int x1,int y0,int y1,int z0,int z1){
        if(HAS_BOUNDS)return NativeBounds.overlaps(m,x0,x1,y0,y1,z0,z1);
        double half=m.getLength()*.5,r=half+2;
        var mid=m.getPosition(half,false);
        return mid.x()+r>=x0&&mid.x()-r<=x1&&mid.z()+r>=z0&&mid.z()-r<=z1;
    }

    private static final class NativeRadii {
        static DoubleDoubleImmutablePair read(RailMath m){return m.getHorizontalRadii();}
    }
    private static final class BetaRadii {
        // 4.0.0 beta 8–10 store exactly the two straight flags and signed
        // radii used by the public accessor in subsequent versions.
        private static Field field(String name){
            try{
                Field f=RailMath.class.getDeclaredField(name);
                if(f.trySetAccessible())return f;
            }catch(NoSuchFieldException ignored){}
            return null;
        }
        private static final Field STRAIGHT1=field("isStraight1"),STRAIGHT2=field("isStraight2"),
                R1=field("r1"),R2=field("r2");
        static DoubleDoubleImmutablePair read(RailMath m){
            if(STRAIGHT1!=null&&STRAIGHT2!=null&&R1!=null&&R2!=null)try{
                return new DoubleDoubleImmutablePair(STRAIGHT1.getBoolean(m)?0:Math.abs(R1.getDouble(m)),
                        STRAIGHT2.getBoolean(m)?0:Math.abs(R2.getDouble(m)));
            }catch(IllegalAccessException ignored){}
            throw new IllegalArgumentException("无法读取 MTR 轨道弯曲半径，请检查 MTR 4.x 版本");
        }
    }
    public static DoubleDoubleImmutablePair radii(RailMath m){
        return HAS_RADII?NativeRadii.read(m):BetaRadii.read(m);
    }
}
