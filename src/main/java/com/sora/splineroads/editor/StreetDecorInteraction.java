package com.sora.splineroads.editor;

import java.util.UUID;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.*;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.*;

/** Both peers pick with normal player reach. Only the server can claim a seat or use an amenity. */
public final class StreetDecorInteraction {
    public record Target(StreetDecor item,int slot){}
    public static Target target(Player player){
        if(player.isSpectator()||!player.isAlive()||player.isPassenger()||player.isShiftKeyDown())return null;
        var held=player.getMainHandItem();
        if(!held.isEmpty()&&!held.is(Items.GLASS_BOTTLE))return null;
        var level=player.level();var eye=player.getEyePosition();var dir=player.getLookAngle();
        double reach=player.blockInteractionRange();var end=eye.add(dir.scale(reach));
        var store=level instanceof ServerLevel server?StreetDecorStore.server(server):StreetDecorStore.client(level);
        var item=store.pickNearby(eye,end,level.getGameTime());if(item==null)return null;
        if(!held.isEmpty()&&item.kind!=StreetDecor.Kind.DRINKING_FOUNTAIN)return null;
        double distance=item.hit(eye,end,level.getGameTime());
        var point=eye.add(dir.scale(distance));
        int slot=item.seatAt(point);
        if(slot<0&&item.gate==null&&item.kind!=StreetDecor.Kind.DRINKING_FOUNTAIN&&item.kind!=StreetDecor.Kind.WORK_STAND)return null;
        var wall=level.clip(new ClipContext(eye,point,ClipContext.Block.OUTLINE,ClipContext.Fluid.NONE,player));
        if(wall.getType()!=HitResult.Type.MISS&&eye.distanceTo(wall.getLocation())<distance-.02)return null;
        var deck=ContinuousCollision.pick(level,eye,dir,distance);
        if(deck!=null&&eye.distanceTo(deck)<distance-.02)return null;
        var occluder=ProjectileUtil.getEntityHitResult(level,player,eye,point,new AABB(eye,point).inflate(1),
            entity->entity.isPickable()&&!entity.isSpectator()&&entity.getRootVehicle()!=player.getRootVehicle());
        if(occluder!=null&&eye.distanceTo(occluder.getLocation())<distance-.02)return null;
        return new Target(item,slot);
    }
    public static boolean use(ServerPlayer player,UUID expected){
        var target=target(player);
        if(target==null||!target.item().id.equals(expected))return false;
        var item=target.item();
        if(item.gate!=null){
            var level=player.serverLevel();long now=level.getGameTime();
            if(item.gate.mode!=BoomGate.Mode.MANUAL){
                player.displayClientMessage(Component.literal(item.gate.mode.label),true);return false;
            }
            if(item.gate.moving(now)||item.gate.open&&item.gate.nearby(level,.65))return false;
            try{StreetDecorStore.checkArea(player,item);}
            catch(IllegalArgumentException denied){player.displayClientMessage(Component.literal(denied.getMessage()),true);return false;}
            var next=StreetDecor.gate(item.id,item.owner,item.foot,item.rotation,!item.gate.open,now,item.gate.mode,item.gate.travel);
            StreetDecorStore.server(level).replace(player,item,next);
            return true;
        }
        if(target.slot()<0)return StreetDecorAmenities.interact(player,target.item());
        boolean seated=StreetSeat.sit(player,target.item(),target.slot());
        player.displayClientMessage(Component.literal(seated?"已入座 · 按潜行键起身":"这个座位已被占用"),true);
        return seated;
    }
    private StreetDecorInteraction(){}
}
