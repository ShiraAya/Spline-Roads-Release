package com.sora.splineroads.editor;

import com.sora.splineroads.graph.Point3;
import com.mojang.authlib.GameProfile;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.phys.*;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.gametest.*;

@GameTestHolder("splineroads")
@PrefixGameTestTemplate(false)
public final class StreetDecorWorldTests {
    @GameTest(template="slope_plot",timeoutTicks=300)
    public static void independentStreetFurnitureSurvivesRoadConstructionAndRemoval(GameTestHelper h){
        var level=h.getLevel();var base=h.absolutePos(new BlockPos(4,27,8));
        var player=FakePlayerFactory.get(level,new GameProfile(UUID.randomUUID(),"SRDecorTest"));
        player.moveTo(base.getX(),base.getY(),base.getZ());
        var graph=GraphStorage.in(level);var store=StreetDecorStore.server(level);
        double x=base.getX()+.5,y=base.getY(),z=base.getZ()+.5;
        var placed=new ArrayList<StreetDecor>();
        double length=4+3*StreetDecor.Kind.FURNITURE.size();
        for(int cx=(int)Math.floor(x-6)>>4;cx<=((int)Math.floor(x+length+6)>>4);cx++)
            for(int cz=(int)Math.floor(z-6)>>4;cz<=((int)Math.floor(z+6)>>4);cz++)level.getChunk(cx,cz);
        int i=0;
        for(var kind:StreetDecor.Kind.FURNITURE){
            var point=new Point3(x+2+3*i,y,z);
            var msg=EditorNetwork.message("streetDecor");
            msg.put("Foot",GraphStorage.point(point));msg.putString("Kind",kind.name());msg.putInt("Rotation",i==0?0:3);
            StreetDecorStore.command(player,msg,new CompoundTag());
            var item=store.objects().stream().filter(d->d.owner.equals(player.getUUID())&&d.kind==kind).findFirst().orElseThrow();
            var box=item.bounds();var ray=new Vec3(point.x(),box.maxY+1,point.z());
            h.assertTrue(store.pick(ray,new Vec3(point.x(),y-.1,point.z()))==item,"无法拾取 "+kind);
            h.assertTrue(level.getBlockCollisions(player,box.inflate(.001)).iterator().hasNext(),"玩家没有接触面 "+kind);
            placed.add(item);i++;
        }
        var shelter=placed.get(0);
        var inside=AABB.ofSize(new Vec3(shelter.foot.x(),y+1.2,z-.50),.4,1.65,.4);
        h.assertFalse(level.getBlockCollisions(player,inside).iterator().hasNext(),"候车亭入口被整体碰撞盒封住");
        var street=JunctionWorldTests.street(player.getUUID(),x,y,z,x+length,y,z);
        var candidate=EditorServer.candidate(player,graph,SpatialRoads.Geometry.of(street));
        EditorServer.finish(player,candidate,graph,new CompoundTag());
        h.assertTrue(graph.graph.segment(street.edge().id())!=null,"道路无法穿过装饰设施");
        var removal=graph.history.pending(player.getUUID(),true);
        EditorServer.applyChange(player,graph,graph.graph.revision(),removal,EditorServer.validateChange(player,graph,removal));
        graph.history.applied(player.getUUID(),true);
        EditorServer.checkpoint(player,removal);
        h.assertTrue(graph.graph.segment(street.edge().id())==null,"道路未移除");
        var restored=StreetDecorStore.read(store.save(new CompoundTag()));
        for(var item:placed){
            h.assertTrue(restored.objects().stream().anyMatch(d->d.id.equals(item.id)&&d.kind==item.kind&&d.rotation==item.rotation&&d.foot.equals(item.foot)),"存档未恢复独立设施 "+item.kind);
            h.assertTrue(store.objects().contains(item),"拆除道路删除了设施 "+item.kind);
            var remove=EditorNetwork.message("streetDecor");remove.putUUID("Remove",item.id);
            StreetDecorStore.command(player,remove,new CompoundTag());
            h.assertFalse(store.objects().contains(item),"单独移除设施失败");
        }
        h.succeed();
    }
}
