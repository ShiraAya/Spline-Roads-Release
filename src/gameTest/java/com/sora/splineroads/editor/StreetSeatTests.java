package com.sora.splineroads.editor;

import com.mojang.authlib.GameProfile;
import com.sora.splineroads.graph.Point3;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.*;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.gametest.*;

@GameTestHolder("splineroads")
@PrefixGameTestTemplate(false)
public final class StreetSeatTests {
    private static void aim(ServerPlayer player,StreetDecor.Seat seat,double distance){
        var dir=Vec3.directionFromRotation(0,seat.yaw());
        var stand=seat.at().add(dir.scale(distance));
        player.moveTo(stand.x,seat.at().y-.5,stand.z);
        var to=seat.at().subtract(player.getEyePosition());
        player.setYRot((float)Math.toDegrees(Math.atan2(-to.x,to.z)));
        player.setXRot((float)-Math.toDegrees(Math.atan2(to.y,to.horizontalDistance())));
    }
    @GameTest(template="slope_plot",timeoutTicks=300)
    public static void seatsValidateSightReserveReleaseAndRemove(GameTestHelper h){
        var level=h.getLevel();var base=h.absolutePos(new BlockPos(6,32,8));
        var one=FakePlayerFactory.get(level,new GameProfile(UUID.randomUUID(),"SRSeatOne"));
        var two=FakePlayerFactory.get(level,new GameProfile(UUID.randomUUID(),"SRSeatTwo"));
        var three=FakePlayerFactory.get(level,new GameProfile(UUID.randomUUID(),"SRSeatThree"));
        var kinds=List.of(StreetDecor.Kind.BUS_SHELTER,StreetDecor.Kind.BENCH,StreetDecor.Kind.PICNIC_TABLE);
        for(int k=0;k<kinds.size();k++){
            var msg=EditorNetwork.message("streetDecor");var kind=kinds.get(k);
            msg.put("Foot",GraphStorage.point(new Point3(base.getX()+.5+5*k,base.getY(),base.getZ()+.5)));
            msg.putString("Kind",kind.name());msg.putInt("Rotation",k==1?3:0);
            StreetDecorStore.command(one,msg,new CompoundTag());
            var item=StreetDecorStore.server(level).objects().stream().filter(i->i.kind==kind&&i.owner.equals(one.getUUID())).findFirst().orElseThrow();
            var seats=item.seats();h.assertTrue(seats.size()==(kind==StreetDecor.Kind.PICNIC_TABLE?4:2),"座位数量");
            // Approach the picnic benches from the outside of the table.
            double approach=kind==StreetDecor.Kind.PICNIC_TABLE?-2.3:2.3;
            var first=seats.get(0);
            aim(one,first,approach*5);
            h.assertFalse(StreetDecorInteraction.use(one,item.id),"越过触及距离");
            aim(one,first,approach);one.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(Items.STICK));
            h.assertFalse(StreetDecorInteraction.use(one,item.id),"持物可坐下");one.setItemInHand(InteractionHand.MAIN_HAND,ItemStack.EMPTY);
            var wall=BlockPos.containing(one.getEyePosition().lerp(first.at(),.40));
            var terrain=level.getBlockState(wall);
            level.setBlockAndUpdate(wall,Blocks.STONE.defaultBlockState());
            h.assertFalse(StreetDecorInteraction.use(one,item.id),"可隔墙入座");
            level.setBlockAndUpdate(wall,terrain);
            h.assertTrue(StreetDecorInteraction.use(one,item.id)&&one.getVehicle() instanceof StreetSeat,"未乘坐 "+kind+" / "+StreetDecorInteraction.target(one));
            aim(two,first,approach);
            h.assertFalse(StreetDecorInteraction.use(two,item.id),"两个玩家占据同一座位");
            aim(two,seats.get(1),approach);
            h.assertTrue(StreetDecorInteraction.use(two,item.id)&&two.getVehicle()!=one.getVehicle(),"不同座位不能各自占用");
            one.stopRiding();aim(three,first,approach);
            h.assertTrue(StreetDecorInteraction.use(three,item.id),"下车后未释放座位");
            var store=StreetDecorStore.server(level);
            var nextFoot=item.foot.add(new Point3(7,1,3));
            var move=EditorNetwork.message("streetDecor");move.putUUID("Edit",item.id);
            move.put("PreviousFoot",GraphStorage.point(item.foot));move.putInt("PreviousRotation",item.rotation);
            move.put("Foot",GraphStorage.point(nextFoot));move.putInt("Rotation",(item.rotation+5)%24);
            try{StreetDecorStore.command(two,move,new CompoundTag());h.fail("非所有者可移动设施");}
            catch(IllegalArgumentException expected){h.assertTrue(store.get(item.id)==item,"拒绝期间设施被修改");}
            StreetDecorStore.command(one,move,new CompoundTag());
            var updated=store.get(item.id);var relocated=updated.seats();
            h.assertTrue(updated.foot.equals(nextFoot)&&updated.rotation==(item.rotation+5)%24,"设施变换未保留");
            h.assertTrue(two.getVehicle().position().distanceTo(relocated.get(1).at())<.001&&three.getVehicle().position().distanceTo(relocated.get(0).at())<.001,"仍坐在原地");
            h.assertTrue(Math.abs(three.getY()-(relocated.get(0).at().y-.575))<1e-6,"移动设施后坐姿高度发生变化");
            var oldContacts=new ArrayList<net.minecraft.world.phys.shapes.VoxelShape>();
            StreetDecorStore.contacts(List.of(),level,item.bounds().inflate(.001)).forEach(oldContacts::add);
            h.assertTrue(oldContacts.isEmpty(),"旧位置有设施碰撞");
            h.assertTrue(StreetDecorStore.contacts(List.of(),level,updated.bounds().inflate(.001)).iterator().hasNext(),"新位置没有碰撞");
            try{StreetDecorStore.command(one,move,new CompoundTag());h.fail("过期的位置覆盖了新位置");}
            catch(IllegalArgumentException expected){h.assertTrue(store.get(item.id)==updated,"过期变更更新了设施");}
            var saved=StreetDecorStore.read(store.save(new CompoundTag())).get(item.id);
            h.assertTrue(saved.foot.equals(nextFoot)&&saved.rotation==updated.rotation&&saved.owner.equals(one.getUUID()),"重载后设施位置或所有权发生变化");
            var remove=EditorNetwork.message("streetDecor");remove.putUUID("Remove",item.id);
            StreetDecorStore.command(one,remove,new CompoundTag());
            h.assertFalse(two.isPassenger()||three.isPassenger(),"移除设施后仍在乘坐");
            h.assertTrue(level.getEntitiesOfClass(StreetSeat.class,updated.bounds().inflate(2)).isEmpty(),"移除后残留座位实体");
        }
        h.succeed();
    }
}
