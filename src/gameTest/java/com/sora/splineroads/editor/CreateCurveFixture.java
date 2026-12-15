package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import com.sora.splineroads.rail.RailSelection;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/** Real Create connection with parallel end tangents. Only the two ends own a block entity. */
public record CreateCurveFixture(BlockPos a, BlockPos b, List<Point3> truth) {
    @SuppressWarnings({"rawtypes","unchecked"})
    private static BlockState state(BlockState state,String key,String value){
        var p=(net.minecraft.world.level.block.state.properties.Property)state.getBlock().getStateDefinition().getProperty(key);
        return state.setValue(p,(Comparable)p.getValue(value).orElseThrow());
    }
    public static CreateCurveFixture install(ServerLevel level,BlockPos a){
        try{
            var straight=state(BuiltInRegistries.BLOCK.get(new ResourceLocation("create","track")).defaultBlockState(),"shape","xo");
            var b=a.offset(10,0,3);
            for(int i=0;i<=10;i++)level.setBlock(a.offset(i,0,-6),straight,2);
            for(int i=1;i<=4;i++){
                level.setBlock(a.west(i),straight,2);
                level.setBlock(b.east(i),straight,2);
            }
            for(var pos:List.of(a,b))level.setBlock(pos,state(straight,"turn","true"),2);
            var couple=Class.forName("net.createmod.catnip.data.Couple");
            var pair=couple.getMethod("create",Object.class,Object.class);
            var material=Class.forName("com.simibubi.create.content.trains.track.TrackMaterial");
            var type=Class.forName("com.simibubi.create.content.trains.track.BezierConnection");
            var ab=new Vec3(1,0,0);var ba=ab.scale(-1);var up=new Vec3(0,1,0);
            var curve=type.getConstructor(couple,couple,couple,couple,boolean.class,boolean.class,material).newInstance(
                    pair.invoke(null,a,b),pair.invoke(null,Vec3.atBottomCenterOf(a).add(ab.scale(.5)),Vec3.atBottomCenterOf(b).add(ba.scale(.5))),
                    pair.invoke(null,ab,ba),pair.invoke(null,up,up),true,false,material.getField("ANDESITE").get(null));
            for(var pos:List.of(a,b)){
                var owner=Objects.requireNonNull(level.getBlockEntity(pos));
                owner.getClass().getMethod("addConnection",type).invoke(owner,a.equals(pos)?curve:type.getMethod("secondary").invoke(curve));
                owner.getClass().getMethod("notifyUpdate").invoke(owner);
            }
            var points=new ArrayList<Point3>();
            for(int i=0;i<=64;i++){
                var p=(Vec3)type.getMethod("getPosition",double.class).invoke(curve,i/64.);
                points.add(new Point3(p.x,p.y,p.z));
            }
            return new CreateCurveFixture(a,b,List.copyOf(points));
        }catch(ReflectiveOperationException error){throw new IllegalStateException(error);}
    }
    public void check(RailSelection.Pair pair,boolean curve){
        var start=curve?a:a.north(6);var end=curve?b:start.east(10);
        if((curve?pair.createAxis()!=-1:pair.createAxis()<=0)||!Set.of(start,end).equals(Set.of(pair.from(),pair.to())))
            throw new AssertionError("Wrong rail endpoints "+pair);
    }
    public String audit(List<Point3> path){
        var first=path.get(0);var last=path.get(path.size()-1);
        if(Math.min(first.distance(truth.get(0))+last.distance(truth.get(64)),
                first.distance(truth.get(64))+last.distance(truth.get(0)))>1e-6)throw new AssertionError("Truncated bed "+first+" "+last);
        double max=0;
        for(var point:truth){
            double nearest=Double.POSITIVE_INFINITY;
            for(int i=1;i<path.size();i++){
                var u=path.get(i-1);var v=path.get(i);var p=point.sub(u);var d=v.sub(u);
                double t=(p.x()*d.x()+p.y()*d.y()+p.z()*d.z())/Math.pow(u.distance(v),2);
                nearest=Math.min(nearest,point.distance(u.mix(v,Math.min(1,Math.max(0,t)))));
            }
            max=Math.max(max,nearest);
        }
        String result="start="+first+" end="+last+" pathSamples="+path.size()+" truth=65 maxDeviation="+max;
        if(max>.01)throw new AssertionError(result);
        return result;
    }
    public String built(ServerLevel level){
        var graph=GraphStorage.in(level).graph;
        for(var e:graph.edges())if(!e.rail().sources().isEmpty()){
            if(!e.rail().sources().get(0).endsWith("/curve"))throw new AssertionError("Not a curve "+e.rail());
            return audit(graph.segment(e.id()).ribbon().stations().stream().map(RoadRibbon.Station::center).toList());
        }
        return null;
    }
    void verify(ServerLevel level,UUID owner){
        for(var owners:List.of(List.of(a),List.of(b),List.<BlockPos>of())){
            var p=truth.get(18);
            var hit=RailSelection.createHit(level,new Vec3(p.x(),p.y()+10,p.z()),new Vec3(0,-1,0),20,owners);
            if(hit==null)throw new AssertionError("No S hit with owners="+owners);
            check(hit.pair(),true);
            var path=RailSelection.readAll(owner,level,List.of(hit.pair())).join().get(0);
            var bed=RailBeds.joined(List.of(path),RailFittings.DEFAULT,0).path();
            for(boolean start:List.of(true,false))RailSelection.curveHandle(level,List.of(hit.pair()),bed,start);
            System.out.println("SR Create verified owners="+owners+" "+audit(bed.points()));
        }
    }
}
