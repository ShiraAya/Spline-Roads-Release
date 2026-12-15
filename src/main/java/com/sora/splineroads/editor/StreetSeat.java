package com.sora.splineroads.editor;

import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.*;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.network.NetworkHooks;
import net.minecraftforge.registries.*;

/** Short-lived vanilla riding anchor. Unoccupied furniture has no entity. */
public final class StreetSeat extends Entity {
    private static final DeferredRegister<EntityType<?>> TYPES=DeferredRegister.create(ForgeRegistries.ENTITY_TYPES,"splineroads");
    public static final RegistryObject<EntityType<StreetSeat>> TYPE=TYPES.register("street_seat",
        ()->EntityType.Builder.<StreetSeat>of(StreetSeat::new,MobCategory.MISC).sized(.20f,.10f)
            .clientTrackingRange(6).updateInterval(20).noSave().noSummon().build("splineroads:street_seat"));
    private UUID facility;
    private int slot;
    public static void register(IEventBus bus){TYPES.register(bus);}
    public StreetSeat(EntityType<? extends StreetSeat> type,Level level){
        super(type,level);noPhysics=true;setNoGravity(true);
    }
    static boolean sit(net.minecraft.server.level.ServerPlayer player,StreetDecor item,int index){
        var level=player.serverLevel();
        var seat=item.seats().get(index);
        var occupied=level.getEntitiesOfClass(StreetSeat.class,item.bounds().inflate(.25),
            e->item.id.equals(e.facility)&&e.slot==index&&e.isVehicle());
        if(!occupied.isEmpty())return false;
        var anchor=TYPE.get().create(level);if(anchor==null)return false;
        anchor.facility=item.id;anchor.slot=index;
        var p=seat.at();anchor.moveTo(p.x,p.y,p.z,seat.yaw(),0);
        if(!level.addFreshEntity(anchor))return false;
        if(!player.startRiding(anchor,true)){anchor.discard();return false;}
        anchor.positionRider(player);
        player.setYBodyRot(seat.yaw());player.setYHeadRot(seat.yaw());
        var forward=Vec3.directionFromRotation(0,seat.yaw());
        player.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES,player.getEyePosition().add(forward));
        return true;
    }
    static void moveOccupied(ServerLevel level,StreetDecor before,StreetDecor after){
        var seats=after.seats();if(seats.isEmpty())return;
        for(var anchor:level.getEntitiesOfClass(StreetSeat.class,before.bounds().inflate(.25),e->before.id.equals(e.facility))){
            var seat=seats.get(anchor.slot);var p=seat.at();
            anchor.moveTo(p.x,p.y,p.z,seat.yaw(),0);
            for(var passenger:anchor.getPassengers()){
                anchor.positionRider(passenger);
                if(passenger instanceof net.minecraft.server.level.ServerPlayer player){
                    if(before.rotation!=after.rotation){
                        player.setYBodyRot(seat.yaw());player.setYHeadRot(seat.yaw());
                        var forward=Vec3.directionFromRotation(0,seat.yaw());
                        player.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES,player.getEyePosition().add(forward));
                    }
                }
            }
            level.getChunkSource().broadcast(anchor,new net.minecraft.network.protocol.game.ClientboundTeleportEntityPacket(anchor));
        }
    }
    static void release(ServerLevel level,StreetDecor item){
        for(var anchor:level.getEntitiesOfClass(StreetSeat.class,item.bounds().inflate(.25),s->item.id.equals(s.facility))){
            anchor.ejectPassengers();anchor.discard();
        }
    }
    @Override public void tick(){
        super.tick();
        if(!level().isClientSide&&!isVehicle())discard();
    }
    @Override protected void positionRider(Entity passenger,MoveFunction move){
        // The folded legs extend below the hip pivot. Lift the avatar two model pixels clear of the slats.
        if(hasPassenger(passenger))move.accept(passenger,getX(),getY()-.575,getZ());
    }
    @Override public Vec3 getDismountLocationForPassenger(LivingEntity passenger){
        // Try the aisle first. Vanilla handles tight spaces where every adjacent pose is obstructed.
        for(int offset:new int[]{0,90,-90,180}){
            var outward=Vec3.directionFromRotation(0,getYRot()+offset);
            for(double distance:new double[]{.95,1.25}){
                var pos=position().add(outward.scale(distance)).add(0,.03,0);
                var box=passenger.getDimensions(Pose.STANDING).makeBoundingBox(pos);
                if(level().noCollision(passenger,box))return pos;
            }
        }
        return super.getDismountLocationForPassenger(passenger);
    }
    @Override protected void defineSynchedData(){}
    @Override protected void readAdditionalSaveData(CompoundTag tag){}
    @Override protected void addAdditionalSaveData(CompoundTag tag){}
    @Override public Packet<ClientGamePacketListener> getAddEntityPacket(){return NetworkHooks.getEntitySpawningPacket(this);}
}
