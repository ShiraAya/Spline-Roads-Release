package com.sora.splineroads.editor;

import com.sora.splineroads.graph.Point3;
import com.sora.splineroads.graph.RoadFixtures.Part;
import java.util.*;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/** Hinge, rendered beam and collision slices share one angle driven by server game time. */
public final class BoomGate {
    private static final int TICKS=20;
    public enum Mode {
        MANUAL("右键开关"),REDSTONE("红石开关"),NEARBY("周围有玩家开启");
        public final String label;
        Mode(String label){this.label=label;}
        public Mode next(){return values()[(ordinal()+1)%values().length];}
    }
    /** Allowed travel in local gate coordinates. The boom runs along the X axis. */
    public enum Travel {
        BOTH("双向",0),POSITIVE("单向 A",1),NEGATIVE("单向 B",-1);
        public final String label;
        public final int sign;
        Travel(String label,int sign){this.label=label;this.sign=sign;}
        public Travel next(){return values()[(ordinal()+1)%values().length];}
    }
    public final Travel travel;
    private static final double HEIGHT=.17,WIDTH=.105;
    private final double length;
    private final boolean telescoping;
    public final Mode mode;
    private long holdUntil;
    private final Point3 pivot,forward,right;
    public final boolean open;
    final long changedAt;
    private long contactTick=Long.MIN_VALUE;
    private List<VoxelShape> contacts;
    private List<Part> resting;

    BoomGate(Point3 foot,int rotation,boolean open,long changedAt){
        this(foot,rotation,open,changedAt,Mode.MANUAL);
    }
    BoomGate(Point3 foot,int rotation,boolean open,long changedAt,Mode mode){
        this(foot,rotation,open,changedAt,mode,Travel.BOTH);
    }
    BoomGate(Point3 foot,int rotation,boolean open,long changedAt,Mode mode,Travel travel){
        this.travel=travel;
        this.mode=mode;length=4.05;telescoping=false;
        double a=Math.toRadians(rotation*15);
        forward=new Point3(Math.cos(a),0,Math.sin(a));
        right=forward.left();
        pivot=foot.add(new Point3(0,1.08,0)).add(right.mul(-.285));
        this.open=open;this.changedAt=changedAt;
    }
    BoomGate(Point3 pivot,Point3 axis,double length,boolean open,long changedAt,Mode mode){
        this.travel=Travel.BOTH;this.pivot=pivot;this.forward=axis;this.right=axis.left();this.length=length;this.telescoping=true;
        this.open=open;this.changedAt=changedAt;this.mode=mode;
    }
    // The original toll arm is 3.2 m upright. Retract extensions under the canopy.
    private double reach(double angle){return !telescoping?length:3.2+(length-3.2)*Math.cos(angle);}
    // Smoothstep is symmetric. Mirror elapsed time to reverse a lowering arm in place.
    long reverseAt(long now){return moving(now)?now-(TICKS-(now-changedAt)):now;}
    boolean held(long now,boolean occupied){
        if(occupied)holdUntil=now+12;
        return now<holdUntil;
    }
    boolean triggered(net.minecraft.world.level.Level level){
        return nearby(level,5,travel.sign);
    }
    boolean nearby(net.minecraft.world.level.Level level,double radius){
        return nearby(level,radius,0);
    }
    private boolean nearby(net.minecraft.world.level.Level level,double radius,int direction){
        var b=sweep();
        var box=new AABB(b.minX-radius,pivot.y()-1.75,b.minZ-radius,b.maxX+radius,pivot.y()+1.35,b.maxZ+radius);
        for(var p:level.getEntitiesOfClass(net.minecraft.world.entity.player.Player.class,box)){
            if(!p.isAlive()||p.isSpectator())continue;
            var v=p.getRootVehicle();
            double y=v.getY()-pivot.y();
            if(y< -1.8||y>.7)continue;
            double x=p.getX()-pivot.x(),z=p.getZ()-pivot.z();
            // A person already crossing holds the arm from either side, but only
            // the selected approach can wake a closed one.
            if(direction!=0&&direction*(x*right.x()+z*right.z())>=0)continue;
            double along=Math.max(0,Math.min(length,x*forward.x()+z*forward.z()));
            if(Math.hypot(x-forward.x()*along,z-forward.z()*along)<radius)return true;
        }
        return false;
    }
    public boolean moving(double time){return changedAt>=0&&time<changedAt+TICKS;}
    private double angle(double time){
        double t=moving(time)?Math.max(0,(time-changedAt)/TICKS):1;
        double eased=t*t*(3-2*t);
        return (open?eased:1-eased)*Math.PI*.5;
    }
    private Point3 axis(double a){return forward.mul(Math.cos(a)).add(new Point3(0,Math.sin(a),0));}
    private Point3 up(double a){return forward.mul(-Math.sin(a)).add(new Point3(0,Math.cos(a),0));}
    private static AABB between(Point3 a,Point3 b){return new AABB(a.x(),a.y(),a.z(),b.x(),b.y(),b.z());}
    public AABB sweep(){
        return between(pivot,pivot.add(forward.mul(length)).add(new Point3(0,length,0))).inflate(.14);
    }
    public List<Part> parts(double time){
        boolean fixed=!moving(time);
        if(fixed&&resting!=null)return resting;
        double a=angle(time),length=reach(a);
        var axis=axis(a);var up=up(a);var base=pivot.add(up.mul(-HEIGHT*.5));
        var parts=new ArrayList<Part>(9);
        for(int i=0;i<9;i++){
            var from=base.add(axis.mul(i*length/9));
            var to=base.add(axis.mul((i+1)*length/9));
            parts.add(new Part(from,to,WIDTH,HEIGHT,(i&1)==0?0xffe0352c:0xfffaf8ee,true,true,right,right,
                    com.sora.splineroads.graph.RoadFixtures.Surface.PAINT,up));
        }
        if(fixed)resting=List.copyOf(parts);
        return parts;
    }
    List<VoxelShape> contacts(long time){
        long tick=moving(time)?time:-1;
        if(tick==contactTick)return contacts;
        double a=angle(time),length=reach(a);
        var axis=axis(a);var up=up(a);
        var extent=new Point3(Math.abs(up.x())*HEIGHT+Math.abs(right.x())*WIDTH,
                Math.abs(up.y())*HEIGHT,Math.abs(up.z())*HEIGHT+Math.abs(right.z())*WIDTH).mul(.5);
        // A single long AABB would block the whole lane at diagonal rotations.
        int n=tick<0&&(open||Math.abs(forward.x()*forward.z())<1e-7)?1:48;
        var result=new ArrayList<VoxelShape>(n);
        for(int i=0;i<n;i++){
            var box=between(pivot.add(axis.mul(i*length/n)),pivot.add(axis.mul((i+1)*length/n)));
            result.add(Shapes.create(box.inflate(extent.x(),extent.y(),extent.z())));
        }
        contactTick=tick;contacts=result;
        return contacts;
    }
}
