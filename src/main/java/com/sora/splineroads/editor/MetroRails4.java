package com.sora.splineroads.editor;

import static com.sora.splineroads.editor.MetroPlan.*;
import java.util.*;
import com.sora.splineroads.rail.MtrRailGeometry;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.mtr.core.data.Position;
import org.mtr.core.data.Rail;
import org.mtr.core.data.TransportMode;
import org.mtr.core.tool.Angle;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectArrayList;

/** Only loaded on the MTR 4 path. The common planner has no binary MTR dependencies. */
final class MetroRails4 {
    private MetroRails4(){}
    private static Position position(BlockPos p){return new Position(p.getX(),p.getY(),p.getZ());}

    /** Platform rail endpoints are ordered in service direction. MTR's
     * newPlatformRail and newTurnBackRail carry their own operational flags.
     * Only the common lead to the siding needs two-way ordinary running. */
    static Rail rail(Span s){
        var p=position(s.from());var q=position(s.to());
        var a=Angle.values()[s.angle1()];var b=Angle.values()[s.angle2()];
        var style=ObjectArrayList.of("default");
        var mode=TransportMode.TRAIN;
        double run=Math.hypot(q.getX()-p.getX(),q.getZ()-p.getZ());
        double rise=Math.abs(q.getY()-p.getY());
        double radius=rise==0?0:Math.min(600,run*run/(10*rise));
        var shape=rise==0?Rail.Shape.QUADRATIC:Rail.Shape.TWO_RADII;
        return switch(s.kind()){
            case PLATFORM -> Rail.newPlatformRail(p,a,q,b,shape,radius,0L,0,0,0,0,0,0,0,0,0,0,0,style,mode);
            case TURNBACK -> Rail.newTurnBackRail(p,a,q,b,shape,radius,0L,0,0,0,0,0,0,0,0,0,0,0,style,mode);
            case ACCESS -> Rail.newRail(p,a,q,b,shape,radius,0L,0,0,0,0,0,0,0,0,0,0,0,style,40,40,false,false,true,false,true,mode);
            case MAIN -> Rail.newRail(p,a,q,b,shape,radius,0L,0,0,0,0,0,0,0,0,0,0,0,style,80,0,false,false,true,false,true,mode);
        };
    }
    static String railId(Span s){return rail(s).getHexId();}
    static List<Vec3> samples(Span s){
        var p=s.from();var q=s.to();
        var a=Angle.values()[s.angle1()];var b=Angle.values()[s.angle2()];
        var rail=rail(s);
        boolean reverse=position(p).compareTo(position(q))>0;
        var math=rail.railMath;
        double length=math.getLength();
        if(!rail.isValid()||!Double.isFinite(length)||length<=0)
            throw new IllegalArgumentException("MTR 轨道无法连接，请调整节点 · "+p.toShortString());
        var radii=MtrRailGeometry.radii(math);
        for(double r:new double[]{radii.leftDouble(),radii.rightDouble()})
            if(r>0&&r<12)throw new IllegalArgumentException("弯道过急，请拉开轨道节点 · "+p.toShortString());
        if(Math.abs(p.getY()-q.getY())>length*.2)
            throw new IllegalArgumentException("高差过大，请增大站距或调低高差 · "+p.toShortString());
        int n=(int)Math.ceil(length/.65);
        var samples=new ArrayList<Vec3>(n+1);
        for(int i=0;i<=n;i++){
            var v=math.getPosition(length*i/n,reverse);
            var sample=new Vec3(v.x(),v.y(),v.z());
            if(!Double.isFinite(v.x()+v.y()+v.z())||i>0&&sample.distanceTo(samples.get(i-1))>.75)
                throw new IllegalArgumentException("MTR 轨道不连续，请调整站位 · "+p.toShortString());
            samples.add(sample);
        }
        if(samples.get(0).distanceTo(Vec3.atBottomCenterOf(p))>.03
                ||samples.get(n).distanceTo(Vec3.atBottomCenterOf(q))>.03
                ||!tangent(samples.get(1).subtract(samples.get(0)),a)
                ||!tangent(samples.get(n-1).subtract(samples.get(n)),b))
            throw new IllegalArgumentException("轨道朝向不符，请调整节点 · "+p.toShortString());
        return samples;
    }
    private static boolean tangent(Vec3 v,Angle a){return v.x()*a.cos+v.z()*a.sin>v.horizontalDistance()*.995;}
}
