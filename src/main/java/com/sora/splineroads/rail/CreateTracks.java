package com.sora.splineroads.rail;

import com.sora.splineroads.graph.Point3;
import com.sora.splineroads.graph.RoadGraph;
import java.lang.reflect.Method;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/** Read-only adapter for Forge Create's ITrackBlock, track entities and BezierConnection.
 * The optional API is resolved only when Create is loaded. Selection and validation read their own level on its owning thread. */
final class CreateTracks {
    private static final int MAX_POINTS = 1800;
    private static final String PREFIX = "com.simibubi.create.content.trains.track.";
    private record Api(Class<?> track, Class<?> entity, Method axes, Method height, Method end, Method bounds, Method connections, Method length, Method position) {
        static Api load() {
            try {
                var track = Class.forName(PREFIX+"ITrackBlock");
                var entity = Class.forName(PREFIX+"TrackBlockEntity");
                var curve = Class.forName(PREFIX+"BezierConnection");
                Class<?>[] context = {BlockGetter.class, BlockPos.class, BlockState.class};
                return new Api(track, entity, track.getMethod("getTrackAxes",context), track.getMethod("getElevationAtCenter",context),
                        track.getMethod("getCurveStart",BlockGetter.class,BlockPos.class,BlockState.class,Vec3.class),
                        curve.getMethod("getBounds"),entity.getMethod("getConnections"), curve.getMethod("getLength"), curve.getMethod("getPosition",double.class));
            } catch (ReflectiveOperationException | LinkageError unsupported) {
                return null;
            }
        }
    }
    private static final Api API = Api.load();
    static boolean node(Block block) { return API != null && API.track().isInstance(block); }
    static boolean available() { return API != null; }

    private record Track(Vec3 center, List<Vec3> axes) {}
    private record Link(BlockPos from, BlockPos to, Object curve) {
        String source() {
            long a=from.asLong(), b=to.asLong();
            return "create:"+Math.min(a,b)+"/"+Math.max(a,b)+(curve==null?"":"/curve");
        }
    }
    private final Level level;
    private final Map<BlockPos,Track> tracks=new HashMap<>();
    private CreateTracks(Level level) {this.level=level;}

    @SuppressWarnings("unchecked")
    private Track track(BlockPos pos) throws ReflectiveOperationException {
        if(tracks.containsKey(pos))return tracks.get(pos);
        if(!level.hasChunkAt(pos))return null;
        var state=level.getBlockState(pos);var block=state.getBlock();Track result=null;
        if(node(block)){
            var center=Vec3.atBottomCenterOf(pos).add(0,(double)API.height.invoke(block,level,pos,state),0);
            var axes=(List<Vec3>)API.axes.invoke(block,level,pos,state);
            result=new Track(center,axes);
        }
        tracks.put(pos,result);
        return result;
    }

    private Vec3 end(BlockPos pos,Vec3 direction) throws ReflectiveOperationException {
        var state=level.getBlockState(pos);
        return (Vec3)API.end.invoke(state.getBlock(),level,pos,state,direction);
    }
    private record Cell(BlockPos pos,Vec3 axis) {}
    private Map<?,?> curves(BlockPos pos) throws ReflectiveOperationException {
        var be=level.getBlockEntity(pos);
        return API.entity.isInstance(be)?(Map<?,?>)API.connections.invoke(be):Map.of();
    }
    private Cell neighbor(Cell cell) throws ReflectiveOperationException {
        var axis=cell.axis;int dx=(int)Math.round(axis.x),dz=(int)Math.round(axis.z);
        if(dx==0&&dz==0)return null;
        var join=end(cell.pos,axis);Cell candidate=null;
        for(int dy=-1;dy<=1;dy++){
            var pos=cell.pos.offset(dx,dy,dz);var other=track(pos);
            if(other==null)continue;
            for(var v:other.axes){
                var facing=v.dot(axis)>0?v:v.scale(-1);
                if(end(pos,facing.scale(-1)).distanceToSqr(join)>1e-8)continue;
                if(candidate!=null)return null;
                candidate=new Cell(pos,facing);
            }
        }
        return candidate;
    }
    private boolean junction(Cell cell) throws ReflectiveOperationException {
        return track(cell.pos).axes.size()>1||!curves(cell.pos).isEmpty()&&neighbor(cell)!=null
                &&neighbor(new Cell(cell.pos,cell.axis.scale(-1)))!=null;
    }
    private List<Cell> run(BlockPos pos,int axisIndex) throws ReflectiveOperationException {
        var root=track(pos);
        if(root==null||axisIndex<0||axisIndex>=root.axes.size())throw new IllegalArgumentException("机械动力轨道方向已变化，请重新点选");
        var seed=new Cell(pos,root.axes.get(axisIndex));var cells=new ArrayDeque<Cell>();cells.add(seed);
        if(!junction(seed))for(int sign:new int[]{-1,1}){
            var step=new Cell(pos,seed.axis.scale(sign));
            while((step=neighbor(step))!=null&&!junction(step)){
                if(cells.size()>=MAX_POINTS-1)throw new IllegalArgumentException("单段轨道太长，请按住 Shift 分段指定两端");
                if(sign<0)cells.addFirst(new Cell(step.pos,step.axis.scale(-1)));else cells.addLast(step);
            }
        }
        return List.copyOf(cells);
    }
    private int axisIndex(Cell cell) throws ReflectiveOperationException {
        var axes=track(cell.pos).axes;
        for(int i=0;i<axes.size();i++)if(Math.abs(axes.get(i).normalize().dot(cell.axis.normalize()))>.99999)return i;
        throw new IllegalArgumentException("轨段方向已变化");
    }
    private RoadGraph.RailPath selected(RailSelection.Pair pair) throws ReflectiveOperationException {
        if(pair.createAxis()==0)return trace(pair.from(),pair.to());
        var ids=new ArrayList<String>();var points=new ArrayList<Point3>();
        if(pair.createAxis()==-1){
            var curve=curves(pair.from()).get(pair.to());
            if(curve==null)throw new IllegalArgumentException("曲线已变化，请重新点选");
            ids.add(new Link(pair.from(),pair.to(),curve).source());
            sample(points,curve,true);
        }else{
            var cells=run(pair.from(),pair.createAxis()-1);var first=cells.get(0);var last=cells.get(cells.size()-1);
            if(!(first.pos.equals(pair.from())&&last.pos.equals(pair.to())||first.pos.equals(pair.to())&&last.pos.equals(pair.from())))
                throw new IllegalArgumentException("轨段端头已变化，请重新点选");
            append(points,end(first.pos,first.axis.scale(-1)));
            // Match the IDs of existing two-endpoint selections and saved beds.
            if(cells.size()==1)ids.add("create:"+first.pos.asLong()+"/axis"+axisIndex(first));
            for(int i=0;i<cells.size();i++){
                var cell=cells.get(i);
                if(i>0)ids.add(new Link(cells.get(i-1).pos,cell.pos,null).source());
                append(points,end(cell.pos,cell.axis));
            }
        }
        return new RoadGraph.RailPath(ids,points);
    }
    static Point3 curveHandle(Level level,List<RailSelection.Pair> pairs,RoadGraph.RailPath bed,boolean start) {
        var track=bed.tracks().get(0);int last=bed.points().size()-1;
        var anchor=bed.points().get(start?0:last);
        if(track.sources().size()!=1||!track.sources().get(0).endsWith("/curve"))return anchor;
        var reader=new CreateTracks(level);
        try{
            for(var pair:pairs)if(pair.createAxis()==-1){
                var curve=reader.curves(pair.from()).get(pair.to());
                if(curve==null||!track.sources().get(0).equals(new Link(pair.from(),pair.to(),curve).source()))continue;
                var tip=track.points().get(start?0:track.points().size()-1);
                for(var pos:List.of(pair.from(),pair.to()))for(var axis:reader.track(pos).axes())for(int sign:new int[]{-1,1}){
                    var into=axis.scale(sign);var joint=reader.end(pos,into);
                    if(Math.hypot(joint.x-tip.x(),joint.z-tip.z())<1e-6)
                        return anchor.add(new Point3(into.x,into.y,into.z));
                }
                throw new IllegalArgumentException("曲线端头已变化，请重新点选");
            }
            return anchor;
        }catch(ReflectiveOperationException e){throw new IllegalArgumentException("无法读取机械动力曲线端头",e);}
    }
    private void sample(List<Point3> points,Object curve,boolean singleCurve) throws ReflectiveOperationException {
        double length=(double)API.length.invoke(curve);
        if(!Double.isFinite(length)||length<=0||length>MAX_POINTS-1)throw new IllegalArgumentException("机械动力轨道曲线超出范围");
        // An S can cross its endpoint chord exactly at t=.5. Use sub-block
        // chords for both the pick and the selected connection, with exact
        // t=0/1 ends. Preserve the shared budget for manual multi-link traces.
        int steps=Math.min(MAX_POINTS-1,(int)Math.ceil(length*(singleCurve?4:1)));
        for(int i=0;i<=steps;i++)append(points,(Vec3)API.position.invoke(curve,(double)i/steps));
    }
    private List<Link> links(BlockPos pos) throws ReflectiveOperationException {
        var here=track(pos);var links=new ArrayList<Link>();
        for(var axis:here.axes())for(int sign:new int[]{-1,1}){
            int dx=(int)Math.round(sign*axis.x), dz=(int)Math.round(sign*axis.z);
            if(dx==0&&dz==0)continue;
            var join=here.center.add(axis.scale(sign*.5));
            for(int dy=-1;dy<=1;dy++){
                var next=pos.offset(dx,dy,dz);var other=track(next);
                if(other==null)continue;
                // Two parallel tracks can be one block apart. Their half-block endpoints must coincide.
                boolean meets=other.axes.stream().anyMatch(v->other.center.add(v.scale(.5)).distanceToSqr(join)<1e-8
                        ||other.center.subtract(v.scale(.5)).distanceToSqr(join)<1e-8);
                if(meets)links.add(new Link(pos,next,null));
            }
        }
        var be=level.getBlockEntity(pos);
        if(API.entity.isInstance(be)){
            var curves=(Map<?,?>)API.connections.invoke(be);
            for(var entry:curves.entrySet())if(entry.getKey() instanceof BlockPos next && track(next)!=null)
                links.add(new Link(pos,next,entry.getValue()));
        }
        return links;
    }
    private RoadGraph.RailPath trace(BlockPos start,BlockPos end) throws ReflectiveOperationException {
        List<Link> route=null;
        for(var first:links(start)){
            var seen=new HashSet<BlockPos>();seen.add(start);
            var walk=new ArrayList<Link>();var step=first;
            while(seen.add(step.to)&&walk.size()<MAX_POINTS){
                walk.add(step);
                if(step.to.equals(end)){
                    if(route!=null)throw new IllegalArgumentException("节点间有多条机械动力轨道，请分段选择");
                    route=walk;break;
                }
                var previous=step.from;
                var next=links(step.to).stream().filter(link->!link.to.equals(previous)).toList();
                if(next.size()!=1)break;
                step=next.get(0);
            }
        }
        if(route==null)throw new IllegalArgumentException("请选取同一段已加载的机械动力轨道两端，并在道岔处分段");
        var ids=new ArrayList<String>();var points=new ArrayList<Point3>();
        append(points,track(start).center);
        for(var link:route){
            ids.add(link.source());
            if(link.curve!=null){
                sample(points,link.curve,false);
            } else {
                // Preserve the grade break at the shared face between a slope and a flat rail.
                var here=track(link.from);var dest=track(link.to).center;
                var axis=here.axes.stream().max(Comparator.comparingDouble(v->Math.abs(v.normalize().dot(dest.subtract(here.center).normalize())))).orElseThrow();
                append(points,here.center.add(axis.scale(Math.copySign(.5,axis.dot(dest.subtract(here.center))))));
            }
            append(points,track(link.to).center);
        }
        var first=track(start);var last=track(end);
        if(points.size()>MAX_POINTS-2)throw new IllegalArgumentException("轨道采样超过预算，请分段选择");
        points.add(0,outerEnd(start,first,points.get(1)));
        points.add(outerEnd(end,last,points.get(points.size()-2)));
        return new RoadGraph.RailPath(ids,points);
    }
    private Point3 outerEnd(BlockPos pos,Track track,Point3 inward) throws ReflectiveOperationException {
        var towards=new Vec3(inward.x(),inward.y(),inward.z()).subtract(track.center);
        var axis=track.axes.stream().max(Comparator.comparingDouble(v->Math.abs(v.normalize().dot(towards)))).orElseThrow();
        var tip=end(pos,axis.scale(axis.dot(towards)>0?-1:1));
        return new Point3(tip.x,tip.y,tip.z);
    }
    private final class Pick {
        final Vec3 eye,ray;
        double depth,lateral=Double.POSITIVE_INFINITY;
        Cell block;
        RailSelection.Pair curve;
        Pick(Vec3 eye,Vec3 ray,double limit){this.eye=eye;this.ray=ray;depth=limit;}
        // Clip in the local frame of the real axis or Bezier chord. The
        // standard sleepers and rail heads extend outside the owner block.
        boolean hits(Vec3 a,Vec3 b){
            var span=b.subtract(a);double horizontal=span.horizontalDistanceSqr();
            if(horizontal<1e-10)return false;
            var delta=eye.subtract(a);double length=Math.sqrt(horizontal);
            double along=(delta.x*span.x+delta.z*span.z)/horizontal;
            double forward=(ray.x*span.x+ray.z*span.z)/horizontal;
            double across=(delta.x*span.z-delta.z*span.x)/length;
            double sideways=(ray.x*span.z-ray.z*span.x)/length;
            double[] range={0,depth+1e-7};
            if(!clip(range,along,forward,0,1)||!clip(range,across,sideways,-1.375,1.375)
                    ||!clip(range,delta.y-along*span.y,ray.y-forward*span.y,-.13,.34375))return false;
            double d=range[0],side=Math.abs(across+d*sideways);
            if(Math.abs(d-depth)<1e-7&&side>=lateral)return false;
            depth=d;lateral=side;return true;
        }
        boolean clip(double[] range,double value,double step,double lo,double hi){
            if(Math.abs(step)<1e-10)return value>=lo&&value<=hi;
            double a=(lo-value)/step,b=(hi-value)/step;
            range[0]=Math.max(range[0],Math.min(a,b));range[1]=Math.min(range[1],Math.max(a,b));
            return range[0]<=range[1];
        }
        void block(BlockPos pos) throws ReflectiveOperationException {
            var track=track(pos);if(track==null)return;
            for(var axis:track.axes)if(hits(end(pos,axis.scale(-1)),end(pos,axis))){block=new Cell(pos,axis);curve=null;}
        }
    }
    // The outline index is a rendering aid. A short transition can straddle
    // chunk boundaries while its owners are loaded but absent from that index.
    // Never request a chunk or create block entities during a pick.
    private void nearbyOwners(BlockPos center,Set<Long> visited,Set<BlockPos> owners){
        int cx=center.getX()>>4,cz=center.getZ()>>4;
        for(int x=cx-1;x<=cx+1;x++)for(int z=cz-1;z<=cz+1;z++){
            if(!visited.add(ChunkPos.asLong(x,z)))continue;
            var chunk=level.getChunkSource().getChunkNow(x,z);
            if(chunk!=null)chunk.getBlockEntities().forEach((pos,entity)->{
                if(!entity.isRemoved()&&API.entity.isInstance(entity))owners.add(pos);
            });
        }
    }
    static RailSelection.Hit pick(Level level,Vec3 eye,Vec3 ray,double reach,Collection<BlockPos> turns){
        try{
            var reader=new CreateTracks(level);var pick=reader.new Pick(eye,ray,reach);
            var seen=new HashSet<BlockPos>();
            var owners=new LinkedHashSet<>(turns);
            var chunks=new HashSet<Long>();
            // Superset of blocks whose out-of-cell sleepers can touch this ray.
            BlockGetter.traverseBlocks(eye,eye.add(ray.scale(reach)),seen,(visited,center)->{
                if(center.distToCenterSqr(eye)>Math.pow(pick.depth+4,2))return Boolean.TRUE;
                if(!level.isOutsideBuildHeight(center))reader.nearbyOwners(center,chunks,owners);
                for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++)for(int y=-1;y<=1;y++){
                    var pos=center.offset(x,y,z).immutable();
                    if(visited.add(pos))try{pick.block(pos);}catch(ReflectiveOperationException e){throw new IllegalArgumentException("无法读取机械动力轨段",e);}
                }
                return null;
            },visited->null);
            var tested=new HashSet<String>();
            for(var pos:owners)if(level.hasChunkAt(pos))for(var entry:reader.curves(pos).entrySet()){
                if(!(entry.getKey() instanceof BlockPos other)||reader.track(other)==null)continue;
                var curve=entry.getValue();var link=new Link(pos,other,curve);
                if(!tested.add(link.source()))continue;
                var bounds=((AABB)API.bounds.invoke(curve)).inflate(1.5);
                if(!bounds.contains(eye)&&bounds.clip(eye,eye.add(ray.scale(pick.depth))).isEmpty())continue;
                var points=new ArrayList<Point3>();reader.sample(points,curve,true);
                for(int i=1;i<points.size();i++){
                    var a=points.get(i-1);var b=points.get(i);
                    if(pick.hits(new Vec3(a.x(),a.y(),a.z()),new Vec3(b.x(),b.y(),b.z()))){
                        pick.curve=new RailSelection.Pair(pos,other,-1);pick.block=null;
                    }
                }
            }
            if(pick.curve!=null)return new RailSelection.Hit(pick.curve,pick.depth);
            if(pick.block==null)return null;
            var cells=reader.run(pick.block.pos,reader.axisIndex(pick.block));var first=cells.get(0);
            return new RailSelection.Hit(new RailSelection.Pair(first.pos,cells.get(cells.size()-1).pos,reader.axisIndex(first)+1),pick.depth);
        }catch(ReflectiveOperationException e){throw new IllegalArgumentException("无法读取机械动力轨段",e);}
    }
    private static void append(List<Point3> points,Vec3 position) {
        var p=new Point3(position.x,position.y,position.z);
        if(!points.isEmpty()&&points.get(points.size()-1).distance(p)<1e-6)return;
        if(points.size()>=MAX_POINTS)throw new IllegalArgumentException("轨道采样超过预算，请分段选择");
        points.add(p);
    }
    static List<RoadGraph.RailPath> read(ServerLevel level,List<RailSelection.Pair> pairs) {
        try {
            var reader=new CreateTracks(level);var paths=new ArrayList<RoadGraph.RailPath>();
            for(var pair:pairs)paths.add(reader.selected(pair));
            return List.copyOf(paths);
        } catch(ReflectiveOperationException e) {
            throw new IllegalArgumentException("当前机械动力版本无法读取轨道曲线",e);
        }
    }
}
