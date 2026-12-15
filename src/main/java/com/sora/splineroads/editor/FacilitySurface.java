package com.sora.splineroads.editor;

import com.sora.splineroads.graph.Point3;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Surface placement ignores the facility's own sampled contact blocks. */
public final class FacilitySurface {
    public static Vec3 pointing(Level level,Vec3 eye,Vec3 ray,double range,net.minecraft.world.entity.Entity viewer){
        var hit=level.clip(new ContinuousCollision.FixtureRay(eye,eye.add(ray.scale(range)),viewer));
        double max=hit.getType()==HitResult.Type.BLOCK?eye.distanceTo(hit.getLocation()):range;
        var road=ContinuousCollision.pick(level,eye,ray,max);
        return road!=null?road:hit.getType()==HitResult.Type.BLOCK?hit.getLocation():null;
    }
    /** Correct a support embedded by a sideways move/rotation, without jumping to an overhead floor. */
    public static Point3 snap(Level level,Point3 foot,double ceiling){
        if(level==null||!Double.isFinite(ceiling))return null;
        double top=Math.max(ceiling,ContinuousCollision.containingDeckTop(level,foot));
        var at=net.minecraft.core.BlockPos.containing(foot.x(),foot.y(),foot.z());
        var point=new Vec3(foot.x(),foot.y(),foot.z());
        var context=new ContinuousCollision.FixtureRay(point,point.add(0,1,0),null);
        for(int below=0;below<=1;below++){
            var pos=at.below(below);var shape=context.getBlockShape(level.getBlockState(pos),level,pos);
            for(var box:shape.toAabbs()){
                double x=foot.x()-pos.getX(),y=foot.y()-pos.getY(),z=foot.z()-pos.getZ();
                if(x>=box.minX-1e-7&&x<=box.maxX+1e-7&&z>=box.minZ-1e-7&&z<=box.maxZ+1e-7
                        &&y>=box.minY-.002&&y<=box.maxY+.002)top=Math.max(top,pos.getY()+box.maxY);
            }
        }
        return below(level,foot,top);
    }
    public static Point3 below(Level level,Point3 foot,double ceiling){
        if(level==null||!Double.isFinite(ceiling))return null;
        double top=Math.min(level.getMaxBuildHeight(),ceiling+.002),bottom=level.getMinBuildHeight();
        if(top<=bottom)return null;
        var from=new Vec3(foot.x(),top,foot.z());var down=new Vec3(0,-1,0);
        var to=new Vec3(foot.x(),bottom,foot.z());var ray=new ContinuousCollision.FixtureRay(from,to,null);
        var nativeHit=level.clip(ray);
        Vec3 nativePoint=nativeHit.getType()==HitResult.Type.BLOCK?nativeHit.getLocation():null;
        if(nativePoint!=null&&nativeHit.isInside()){
            // VoxelShape.clip probes 0.1% along the full ray before intersecting.
            // A long downward ray may therefore report a point inside a slab even
            // when its origin is just above the top; use the exact shape entry.
            var pos=nativeHit.getBlockPos();var shape=ray.getBlockShape(level.getBlockState(pos),level,pos);
            var exact=net.minecraft.world.phys.AABB.clip(shape.toAabbs(),from,to,pos);
            if(exact!=null)nativePoint=exact.getLocation();
        }
        double max=nativePoint!=null?from.distanceTo(nativePoint):top-bottom;
        var road=ContinuousCollision.pick(level,from,down,max);
        var hit=road!=null?road:nativePoint;
        return hit==null?null:new Point3(foot.x(),hit.y,foot.z());
    }
    private FacilitySurface(){}
}
