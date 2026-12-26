package com.sora.splineroads.editor;

import static com.sora.splineroads.editor.MetroPlan.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;
import org.mtr.core.data.Position;
import org.mtr.core.data.Rail;
import org.mtr.core.data.TransportMode;
import org.mtr.core.tool.Angle;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectArrayList;

/** Loaded only behind the version-checked MTR bridge. Coordinates stay in
 * node blocks until RailMath supplies physical centreline coordinates. */
final class MetroRails {
    private final List<Span> spans=new ArrayList<>();
    private final Direction forward;
    private final Angle along;
    private final Request request;
    private static final int THROAT=28;
    private static final int CLEAR=4;

    private MetroRails(Request request){
        this.request=request;
        var stops=request.stops();
        if(request.mode()==Mode.GROUP){
            if(stops.size()<2)throw new IllegalArgumentException("请放置至少两座车站");
            var delta=stops.get(stops.size()-1).center().subtract(stops.get(0).center());
            forward=Math.abs(delta.getX())>=Math.abs(delta.getZ())
                    ?delta.getX()>0?Direction.EAST:Direction.WEST
                    :delta.getZ()>0?Direction.SOUTH:Direction.NORTH;
        }else{
            forward=request.direction();
            if(forward!=Direction.EAST&&forward!=Direction.SOUTH)
                throw new IllegalArgumentException("请选择东西或南北站台");
            if(request.mode()==Mode.SINGLE||request.mode()==Mode.EXTEND){
                if(stops.size()!=1)throw new IllegalArgumentException("请放置一座车站");
            }else{
                if(stops.size()!=2||request.sites().size()!=2)throw new IllegalArgumentException("请选择两座既有车站");
                for(int i=0;i<2;i++){
                    var site=request.sites().get(i);
                    if((i==0&&site.forward()!=forward)||!site.stop().equals(stops.get(i)))
                        throw new IllegalArgumentException("车站或站台信息已变化，请刷新站表");
                }
            }
        }
        along=switch(forward){
            case EAST -> Angle.E;
            case SOUTH -> Angle.S;
            case WEST -> Angle.W;
            default -> Angle.N;
        };
    }
    static MetroPlan plan(Request request){return plan(request,-1);}
    static MetroPlan plan(Request request,int sidingAngle){
        return new MetroRails(request).build(sidingAngle);
    }
    private static Position position(BlockPos p){return new Position(p.getX(),p.getY(),p.getZ());}

    /** Platform rail endpoints are ordered in service direction. MTR's
     * newPlatformRail and newTurnBackRail carry their own operational flags.
     * Only the common lead to the siding needs two-way ordinary running. */
    static String railId(Span s){return rail(s).getHexId();}
    static Rail rail(Span s){
        var p=position(s.from());var q=position(s.to());
        var a=Angle.values()[s.angle1()];var b=Angle.values()[s.angle2()];
        var style=ObjectArrayList.of("default");
        var mode=TransportMode.TRAIN;
        double run=Math.hypot(q.getX()-p.getX(),q.getZ()-p.getZ());
        double rise=Math.abs(q.getY()-p.getY());
        double radius=rise==0?0:Math.min(600,run*run/(10*rise));
        var shape=rise==0?Rail.Shape.QUADRATIC:Rail.Shape.TWO_RADII;
        // MTR 4.1 adds a tilt profile. SR uses level rails with no banking.
        return switch(s.kind()){
            case PLATFORM -> Rail.newPlatformRail(p,a,q,b,shape,radius,0L,0,0,0,0,0,0,0,0,0,0,0,style,mode);
            case TURNBACK -> Rail.newTurnBackRail(p,a,q,b,shape,radius,0L,0,0,0,0,0,0,0,0,0,0,0,style,mode);
            case ACCESS -> Rail.newRail(p,a,q,b,shape,radius,0L,0,0,0,0,0,0,0,0,0,0,0,style,40,40,false,false,true,false,true,mode);
            case MAIN -> Rail.newRail(p,a,q,b,shape,radius,0L,0,0,0,0,0,0,0,0,0,0,0,style,80,0,false,false,true,false,true,mode);
        };
    }
    private void add(BlockPos p,Angle a,BlockPos q,Angle b,Kind kind,int station,int track){
        var rail=rail(new Span(p,q,a.ordinal(),b.ordinal(),kind,station,track,List.of()));
        boolean reverse=position(p).compareTo(position(q))>0;
        var math=rail.railMath;
        double length=math.getLength();
        if(!rail.isValid()||!Double.isFinite(length)||length<=0)
            throw new IllegalArgumentException("MTR 轨道无法连接，请调整节点 · "+p.toShortString());
        var radii=math.getHorizontalRadii();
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
        spans.add(new Span(p,q,a.ordinal(),b.ordinal(),kind,station,track,samples));
    }
    private static boolean tangent(Vec3 v,Angle a){return v.x*a.cos+v.z*a.sin>v.horizontalDistance()*.995;}
    private void link(BlockPos p,Angle a,BlockPos q,Angle b,int track){
        if(track==1)add(p,a,q,b,Kind.MAIN,-1,track);
        else add(q,b,p,a,Kind.MAIN,-1,track);
    }
    private void link(BlockPos p,BlockPos q,int track){link(p,along,q,along.getOpposite(),track);}
    private int along(BlockPos v){return v.getX()*forward.getStepX()+v.getZ()*forward.getStepZ();}
    private int across(BlockPos v){return v.getZ()*forward.getStepX()-v.getX()*forward.getStepZ();}
    private BlockPos point(Stop stop,int track,int distance){
        return stop.center().relative(forward,distance)
                .relative(forward.getClockWise(),stop.trackOffset(track));
    }
    private void between(Stop first,Stop second,int front,int back){
        var delta=second.center().subtract(first.center());
        int x=along(delta)-front+back,z=across(delta);
        if(x<=0)throw new IllegalArgumentException(first.name()+" 至 "+second.name()+" 站区相交或未沿站台方向前进，请调整站位或顺序");
        // A direct native S-curve is sufficient for a shallow offset. For
        // large offsets the two translated S-curves would converge. Instead
        // turn via two distinct nodes, spaced normal to their common heading.
        boolean split=Math.abs(z)>.4*x;
        double theta=Math.atan2(Math.abs(z),x);
        int turns=Math.min(4,Math.max(2,(int)Math.round(2*theta/(Math.PI/8))));
        Angle heading=along.add(Angle.values()[Math.floorMod(z<0?-turns:turns,16)]);
        var middle=first.center().relative(forward,front+x/2)
                .relative(forward.getClockWise(),z/2).atY(Math.floorDiv(first.y()+second.y(),2));
        for(int track=1;track<=2;track++){
            var p=point(first,track,front);var q=point(second,track,back);
            if(!split)link(p,q,track);
            else{
                double gap=(first.trackOffset(track)+second.trackOffset(track))*.5;
                var pivot=middle.offset((int)Math.round(-heading.sin*gap),0,(int)Math.round(heading.cos*gap));
                link(p,along,pivot,heading.getOpposite(),track);
                link(pivot,heading,q,along.getOpposite(),track);
            }
        }
    }
    private int half(int index){
        return request.length(index)/2;
    }
    private static Angle heading(Direction d){
        return switch(d){case EAST->Angle.E;case SOUTH->Angle.S;case WEST->Angle.W;default->Angle.N;};
    }
    private Direction travel(int i){
        var axis=request.sites().get(i).forward();
        return request.sign(i)>0?axis:axis.getOpposite();
    }
    /** The two approach tangents meet at the intersection of the station
     * axes. Match the outbound platform to the inbound one, including when
     * these have different local numbers. RailMath fits the straight + arc. */
    private MetroPlan corner(int sidingAngle){
        var a=request.sites().get(0);var b=request.sites().get(1);
        var u=travel(0);var v=travel(1);
        var first=heading(u);var last=heading(v);
        int sa=request.sign(0),sb=request.sign(1);
        var start=a.stop().center().relative(u,-half(0)-THROAT);
        var end=b.stop().center().relative(v,half(1)+THROAT);
        for(int t=1;t<=2;t++){
            int ta=request.track(0,t),tb=request.track(1,t);
            var p=a.node(sa,ta);var q=b.node(-sb,tb);
            var d=q.subtract(p);
            int run=d.get(u.getAxis())*u.getAxisDirection().getStep();
            int out=d.get(v.getAxis())*v.getAxisDirection().getStep();
            if(run<=0||out<=0)throw new MetroSurvey.Conflict(run<=0?p:q,"站端已越过转角，请沿两站的轴线留出弯道空间");
            if(Math.min(run,out)<12)throw new MetroSurvey.Conflict(run<out?p:q,"内轨转弯空间不足，实际可用 "+Math.min(run,out)+" 米，最小半径 12 米");
            link(p,first,q,last.getOpposite(),t);
            if(request.access())link(start,first,a.node(-sa,ta),first.getOpposite(),t);
            if(request.turnback())link(b.node(sb,tb),last,end,last.getOpposite(),t);
        }
        if(request.turnback())add(end,last,end.relative(v,request.length()+4),last.getOpposite(),Kind.TURNBACK,-1,0);
        if(request.access())lead(sidingAngle,start,u,first);
        return new MetroPlan(request,forward,spans);
    }
    private MetroPlan build(int sidingAngle){
        if(request.corner())return corner(sidingAngle);
        var stops=request.stops();
        int last=stops.size()-1;
        boolean access=(request.mode()==Mode.LINK||request.mode()==Mode.GROUP)&&request.access();
        boolean turnback=(request.mode()==Mode.LINK||request.mode()==Mode.GROUP)&&request.turnback();
        var start=stops.get(0).center().relative(forward,-half(0)-THROAT);
        var end=stops.get(last).center().relative(forward,half(last)+THROAT);
        for(int i=0;i<stops.size();i++){
            var stop=stops.get(i);
            int front=half(i),back=-front;
            for(int track=1;track<=2;track++){
                var p=point(stop,track,back);var q=point(stop,track,front);
                var approach=p.relative(forward,-CLEAR);var exit=q.relative(forward,CLEAR);
                if(i==0&&access)link(start,approach,track);
                // Each station owns both the platform and its four straight
                // stubs. A later connection starts at the existing outer nodes.
                if(request.mode()!=Mode.LINK){
                    link(approach,p,track);
                    if(track==1)add(p,along,q,along.getOpposite(),Kind.PLATFORM,i,track);
                    else add(q,along.getOpposite(),p,along,Kind.PLATFORM,i,track);
                    link(q,exit,track);
                }
                if(i==last&&turnback)link(exit,end,track);
            }
            if(i>0)between(stops.get(i-1),stop,half(i-1)+CLEAR,back-CLEAR);
        }
        // The whole consist must fit beyond the far turnout before reversing.
        if(turnback)add(end,along,end.relative(forward,request.length()+4),along.getOpposite(),Kind.TURNBACK,-1,0);
        if(access)lead(sidingAngle,start,forward,along);
        return new MetroPlan(request,forward,spans);
    }
    private void lead(int sidingAngle,BlockPos start,Direction forward,Angle along){
        var siding=request.siding();
        if(siding==null)add(start.relative(forward,-12),along,start,along.getOpposite(),Kind.ACCESS,-1,0);
        else{
            Angle approach=sidingAngle<0?along:Angle.values()[sidingAngle];
            if(start.equals(siding)){
                if(approach!=along)throw new IllegalArgumentException("侧线开口方向与首站相反");
            }else{
                var d=start.subtract(siding);
                if(d.get(forward.getAxis())*forward.getAxisDirection().getStep()<=0||d.getX()*approach.cos+d.getZ()*approach.sin<0)
                    throw new IllegalArgumentException("请选择位于首站后方、朝向首站的车厂侧线开口端");
                add(siding,approach,start,along.getOpposite(),Kind.ACCESS,-1,0);
            }
        }
    }
}
