package com.sora.splineroads.editor;

import java.nio.file.*;
import java.util.*;
import com.sora.splineroads.editor.models.FacilityCatalog;
import com.sora.splineroads.graph.Point3;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/** Walk a five-storey switchback staircase using vanilla player collision and step height. */
public final class FacilityBuildingWalk {
    private final ServerPlayer player;
    private final Point3 foot;
    private final int rotation;
    private int moves;

    private FacilityBuildingWalk(ServerPlayer player, Point3 foot, int rotation) {
        this.player=player;this.foot=foot;this.rotation=rotation;
    }
    public static void verify(GameTestHelper h,ServerPlayer p,Path source)throws Exception{
        boolean control=Files.isDirectory(source);
        var dest=Path.of("sr_facilities", "Komachi-ya.bbmodel");
        if(control){
            var folder=Files.createDirectories(Path.of("sr_facilities","Walk-5"));
            for(var file:List.of("walk.json","walk.png"))Files.copy(source.resolve(file),folder.resolve(file),StandardCopyOption.REPLACE_EXISTING);
        }else Files.copy(source,dest,StandardCopyOption.REPLACE_EXISTING);
        long start=System.nanoTime();
        FacilityCatalog.reload();
        var model=FacilityCatalog.current().byId().values().stream().filter(m->m.name.equals(control?"Walk-5":"Komachi-ya")).findFirst()
                .orElseThrow(()->new AssertionError(FacilityCatalog.current().errors()));
        h.assertTrue(!model.cubes.isEmpty(),"empty walk model");
        System.out.printf(Locale.ROOT,"WALK model=%s cubes=%d import_ms=%.2f key=%s%n",model.name,model.cubes.size(),(System.nanoTime()-start)/1e6,model.id);
        var pos=h.absolutePos(new BlockPos(5,25,5));var foot=new Point3(pos.getX(),pos.getY(),pos.getZ());
        for(int x=-12;x<=12;x++)for(int z=-12;z<=12;z++)
            p.serverLevel().setBlockAndUpdate(pos.offset(x,-1,z),Blocks.STONE.defaultBlockState());
        for(int r:new int[]{0,1,3}){
            var walk=new FacilityBuildingWalk(p,foot,r);var spawn=walk.world(0,-81);
            p.getAbilities().flying=false;p.noPhysics=false;p.setPos(spawn.x,foot.y()+.4,spawn.z);
            var msg=EditorNetwork.message("streetDecor");msg.putString("Kind","CUSTOM");msg.putString("Model",model.id);
            msg.putInt("Rotation",r);msg.put("Foot",GraphStorage.point(foot));
            StreetDecorStore.command(p,msg,new CompoundTag());
            var item=StreetDecorStore.server(p.serverLevel()).objects().stream().filter(d->d.foot.equals(foot)&&d.modelId.equals(model.id)).findFirst().orElseThrow();
            var geometry=model.collision(r);int[] total={0};geometry.visit(geometry.bounds().inflate(.001),b->total[0]++);
            p.move(MoverType.SELF,new Vec3(0,-1,0));
            long begin=System.nanoTime();
            walk.path();
            System.out.printf(Locale.ROOT,"WALK angle=%d cells_in_full_audit=%d vanilla_player_moves=%d roundtrip_ms=%.2f%n",
                    r*15,total[0],walk.moves,(System.nanoTime()-begin)/1e6);
            StreetDecorStore.server(p.serverLevel()).replace(p,item,null);
        }
    }
    private Vec3 world(double x,double z){
        return new Vec3(x/16,0,z/16).yRot((float)Math.toRadians(-rotation*15)).add(foot.x(),foot.y(),foot.z());
    }
    private void go(double x,double z){
        Vec3 target=world(x,z);
        for(int i=0;i<180;i++){
            double dx=target.x-player.getX(),dz=target.z-player.getZ(),length=Math.hypot(dx,dz);
            if(length<.012)return;
            double step=Math.min(.09,length)/length;
            player.move(MoverType.SELF,new Vec3(dx*step,-.12,dz*step));moves++;
        }
        var local=player.position().subtract(foot.x(),foot.y(),foot.z()).yRot((float)Math.toRadians(rotation*15)).scale(16);
        throw new AssertionError("angle="+rotation*15+" route blocked to "+x+","+z+" at "+local);
    }
    private void level(int floor,double height){
        double actual=player.getY()-foot.y();
        if(Math.abs(actual-height)>.035)throw new AssertionError("angle="+rotation*15+" floor="+floor+" height="+actual+" expected="+height);
        System.out.printf(Locale.ROOT,"WALK angle=%d floor=%d actual_foot_y=%.3f%n",rotation*15,floor,actual);
    }
    public record Target(double x,double z,int floor){}
    public static List<Target> route(){
        var path=new ArrayList<Target>();
        path.add(new Target(0,-20,1));path.add(new Target(0,-33,-1));path.add(new Target(26,-33,-1));
        for(int f=2;f<=5;f++){
            path.add(new Target(26,8.0,-1));path.add(new Target(54,8.0,-1));path.add(new Target(54,-33,-1));
            path.add(new Target(26,-33,-1));path.add(new Target(0,-33,f));path.add(new Target(26,-33,-1));
        }
        for(int f=4;f>=1;f--){
            path.add(new Target(54,-33,-1));path.add(new Target(54,8.0,-1));path.add(new Target(26,8.0,-1));
            path.add(new Target(26,-33,-1));path.add(new Target(0,-33,f));
        }
        path.add(new Target(0,-81,0));return path;
    }
    public static double height(int f){return f==0?0:f==1?3.52/16:(4+(f-1)*40)/16d;}
    private void path(){
        for(var point:route()){
            go(point.x,point.z);
            if(point.floor>=0)level(point.floor,height(point.floor));
        }
    }
}
