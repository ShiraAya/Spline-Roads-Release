package com.sora.splineroads.editor.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.Input;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.MovementInputUpdateEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** The remote camera replaces the client's terrain cache, but vanilla still
 * ticks the local body. Keep that body still until its own terrain returns. */
@Mod.EventBusSubscriber(modid="splineroads",value=Dist.CLIENT)
public final class EditorBodyGuard {
    private static Hold current;
    private static final class Hold {
        final LocalPlayer player;
        final ClientLevel level;
        final boolean noGravity;
        int owners;
        boolean finished;
        Hold(Minecraft mc){player=mc.player;level=mc.level;noGravity=player.isNoGravity();}
        void apply(){
            player.setNoGravity(true);player.setDeltaMovement(Vec3.ZERO);
            player.xxa=player.yya=player.zza=0;player.setJumping(false);
            // Vanilla processes this queued jump after Forge's input event.
            player.autoJumpTime=0;clearInput(player.input);
        }
        void finish(){if(!finished){finished=true;player.setNoGravity(noGravity);}}
    }
    static final class Lease {
        private final Hold hold;
        private boolean closed;
        private Lease(Hold hold){this.hold=hold;hold.owners++;}
        void close(){if(!closed){closed=true;hold.owners--;}}
    }
    static Lease acquire(Minecraft mc){
        if(current==null||current.player!=mc.player||current.level!=mc.level){
            if(current!=null)current.finish();
            current=new Hold(mc);
        }
        // Reopening during chunk restoration shares the original state. An
        // older screen's release cannot clear the new screen's ownership.
        var lease=new Lease(current);current.apply();return lease;
    }
    private static boolean bodyTerrainReady(Hold hold){
        var center=hold.player.chunkPosition();var chunks=hold.level.getChunkSource();
        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)
            if(chunks.getChunkNow(center.x+x,center.z+z)==null)return false;
        return true;
    }
    private static void clearInput(Input input){
        if(input==null)return;
        input.leftImpulse=input.forwardImpulse=0;
        input.up=input.down=input.left=input.right=input.jumping=input.shiftKeyDown=false;
    }
    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void movementInput(MovementInputUpdateEvent event){
        var hold=current;var mc=Minecraft.getInstance();
        if(hold==null||event.getEntity()!=hold.player||mc.player!=hold.player||mc.level!=hold.level)return;
        // KeyboardInput runs after ClientTick.START, including while the body
        // chunks return after close. Clear its new input before vanilla travel.
        hold.apply();clearInput(event.getInput());
    }
    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event){
        if(event.phase!=TickEvent.Phase.START||current==null)return;
        var mc=Minecraft.getInstance();var hold=current;
        if(mc.player!=hold.player||mc.level!=hold.level||hold.player.isRemoved()||!hold.player.isAlive()
                ||hold.owners==0&&bodyTerrainReady(hold)){
            hold.finish();current=null;return;
        }
        // Never restore a saved position: a server teleport remains authoritative.
        // Flying, mayfly and invulnerability are untouched throughout the lease.
        hold.apply();
    }
    private EditorBodyGuard(){}
}
