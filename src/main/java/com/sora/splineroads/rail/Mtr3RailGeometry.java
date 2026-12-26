package com.sora.splineroads.rail;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import mtr.data.Rail;
import mtr.data.RailAngle;
import mtr.data.RailType;
import mtr.data.RailwayData;
import mtr.data.TransportMode;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

/** Native MTR 3 adapter. Only called behind the Fabric version gate. */
public final class Mtr3RailGeometry {
    private Mtr3RailGeometry(){}
    private static final RailAngle[] DIRECTIONS=RailAngle.values();
    private static final double MIN_RADIUS=12;

    // RailwayData 3.2.2 exposes containsRail but no getter for either the
    // per-level graph or the arc radii. Resolve these fields once. Never
    // substitute cached client data or an unverified chord for a live rail.
    private static Field requireField(Class<?> owner,String name,Class<?> type){
        try{
            Field field=owner.getDeclaredField(name);
            if(field.getType()==type&&field.trySetAccessible())return field;
        }catch(NoSuchFieldException|SecurityException e){
            throw new IllegalStateException("无法读取 MTR 3.x 轨道数据 "+name,e);
        }
        throw new IllegalStateException("MTR 3.x 轨道字段不可访问 "+name);
    }
    private static final class Data {
        static final Field RAILS=requireField(RailwayData.class,"rails",Map.class);
    }
    private static final class Arcs {
        static final Field STRAIGHT1=requireField(Rail.class,"isStraight1",boolean.class);
        static final Field STRAIGHT2=requireField(Rail.class,"isStraight2",boolean.class);
        static final Field R1=requireField(Rail.class,"r1",double.class);
        static final Field R2=requireField(Rail.class,"r2",double.class);
    }
    public static boolean available(){
        try{
            return Data.RAILS!=null&&Arcs.STRAIGHT1!=null&&Arcs.STRAIGHT2!=null&&Arcs.R1!=null&&Arcs.R2!=null;
        }catch(LinkageError e){
            com.mojang.logging.LogUtils.getLogger().warn("MTR 3 rail data unavailable",e);
            return false;
        }
    }
    /** The owning server thread alone can read or mutate this map. */
    @SuppressWarnings("unchecked")
    public static Map<BlockPos,Map<BlockPos,Rail>> rails(RailwayData data){
        if(data==null)throw new IllegalArgumentException("MTR 3.x 路网尚未载入");
        try{
            var map=(Map<BlockPos,Map<BlockPos,Rail>>)Data.RAILS.get(data);
            if(map==null)throw new IllegalStateException("MTR 3.x 路网尚未就绪");
            return map;
        }catch(IllegalAccessException|LinkageError e){
            throw new IllegalStateException("无法读取 MTR 3.x 路网，请核对版本与访问权限",e);
        }
    }
    public static String id(BlockPos from,BlockPos to){
        // MTR 3 stores two directed entries per physical rail, with no
        // per-edge UUID. BlockPos packing is lossless within world limits.
        boolean order=from.compareTo(to)<0;
        return "mtr3:"+Long.toHexString((order?from:to).asLong())+":"+Long.toHexString((order?to:from).asLong());
    }
    public static Rail rail(BlockPos from,int angle1,BlockPos to,int angle2,String kind){
        return rail(from,angle1,to,angle2,kind,false);
    }
    public static Rail rail(BlockPos from,int angle1,BlockPos to,int angle2,String kind,boolean reverse){
        if(from.equals(to)||angle1<0||angle1>=16||angle2<0||angle2>=16)
            throw new IllegalArgumentException("MTR 3.x 轨道端点或方向无效");
        var type=switch(kind){
            case "PLATFORM" -> RailType.PLATFORM;
            case "TURNBACK" -> RailType.TURN_BACK;
            case "ACCESS" -> RailType.STONE; // 40 km/h, either direction
            case "MAIN" -> reverse?RailType.NONE:RailType.IRON; // 80 km/h, one direction
            default -> throw new IllegalArgumentException("未知的轨道类型 "+kind);
        };
        // RailAngle points into the rail at both ends. Reversing the
        // entry exchanges (node, angle) pairs, without rotating either.
        return reverse
                ?new Rail(to,DIRECTIONS[angle2],from,DIRECTIONS[angle1],type,TransportMode.TRAIN)
                :new Rail(from,DIRECTIONS[angle1],to,DIRECTIONS[angle2],type,TransportMode.TRAIN);
    }
    private static void checkRadius(Rail rail,BlockPos from){
        try{
            if(!Arcs.STRAIGHT1.getBoolean(rail)&&Math.abs(Arcs.R1.getDouble(rail))<MIN_RADIUS
                ||!Arcs.STRAIGHT2.getBoolean(rail)&&Math.abs(Arcs.R2.getDouble(rail))<MIN_RADIUS)
                throw new IllegalArgumentException("弯道过急，请拉开轨道节点 · "+from.toShortString());
        }catch(IllegalAccessException|LinkageError e){
            throw new IllegalStateException("无法核对 MTR 3.x 轨道半径",e);
        }
    }
    private static boolean tangent(Vec3 v,RailAngle direction){
        return v.x*direction.cos+v.z*direction.sin>v.horizontalDistance()*.995;
    }
    public static List<Vec3> samples(BlockPos from,int angle1,BlockPos to,int angle2,String kind){
        Rail forward=rail(from,angle1,to,angle2,kind);
        Rail backward=rail(from,angle1,to,angle2,kind,true);
        double length=forward.getLength();
        if(!forward.isValid()||!backward.isValid()||!forward.goodRadius()||!backward.goodRadius()
                ||!Double.isFinite(length)||length<=0||!Double.isFinite(backward.getLength())
                ||Math.abs(length-backward.getLength())>.03)
            throw new IllegalArgumentException("MTR 3.x 轨道无法连接，请调整节点 · "+from.toShortString());
        checkRadius(forward,from);
        checkRadius(backward,to);
        if(Math.abs((double)from.getY()-to.getY())>length*.2)
            throw new IllegalArgumentException("高差过大，请增大站距或调低高差 · "+from.toShortString());
        int steps=(int)Math.ceil(length/.65);
        var points=new ArrayList<Vec3>(steps+1);
        for(int i=0;i<=steps;i++){
            Vec3 p=forward.getPosition(length*i/steps);
            if(!Double.isFinite(p.x+p.y+p.z)||i>0&&p.distanceTo(points.get(i-1))>.75)
                throw new IllegalArgumentException("MTR 3.x 轨道不连续，请调整节点 · "+from.toShortString());
            points.add(p);
        }
        if(points.get(0).distanceTo(Vec3.atBottomCenterOf(from))>.03
                ||points.get(steps).distanceTo(Vec3.atBottomCenterOf(to))>.03
                ||!tangent(points.get(1).subtract(points.get(0)),forward.facingStart)
                ||!tangent(points.get(steps-1).subtract(points.get(steps)),forward.facingEnd))
            throw new IllegalArgumentException("轨道朝向不符，请调整节点 · "+from.toShortString());
        return List.copyOf(points);
    }

    /** One physical edge in the user's requested direction. A NONE entry
     * reserves the reverse side of a one-way rail and is not a second rail. */
    public record Track(BlockPos start,BlockPos end,Rail rail,boolean reverse){
        public Vec3 at(double d){return rail.getPosition(reverse?rail.getLength()-d:d);}
    }
    private static boolean usable(Rail rail){
        return rail!=null&&rail.transportMode==TransportMode.TRAIN&&rail.railType!=RailType.NONE&&rail.isValid();
    }
    public static Track track(Map<BlockPos,Map<BlockPos,Rail>> rails,BlockPos start,BlockPos end){
        Rail out=rails.getOrDefault(start,Map.of()).get(end);
        Rail back=rails.getOrDefault(end,Map.of()).get(start);
        if(start.compareTo(end)<0){
            if(usable(out))return new Track(start,end,out,false);
            if(usable(back))return new Track(start,end,back,true);
        }else{
            if(usable(back))return new Track(start,end,back,true);
            if(usable(out))return new Track(start,end,out,false);
        }
        return null;
    }
}
