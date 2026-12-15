package com.sora.splineroads.editor;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.stats.Stats;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemUtils;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionUtils;
import net.minecraft.world.item.alchemy.Potions;

final class StreetDecorAmenities {
    static boolean interact(ServerPlayer player,StreetDecor item){
        var hand=player.getMainHandItem();
        var level=player.serverLevel();
        if(item.kind==StreetDecor.Kind.DRINKING_FOUNTAIN){
            if(!hand.isEmpty()&&!hand.is(Items.GLASS_BOTTLE))return false;
            var nozzle=item.spout();
            level.sendParticles(ParticleTypes.SPLASH,nozzle.x,nozzle.y,nozzle.z,12,.04,.06,.04,.05);
            boolean filling=hand.is(Items.GLASS_BOTTLE);
            level.playSound(null,nozzle.x,nozzle.y,nozzle.z,filling?SoundEvents.BOTTLE_FILL:SoundEvents.GENERIC_SPLASH,
                    SoundSource.BLOCKS,.65f,1.1f);
            if(filling){
                var water=PotionUtils.setPotion(new ItemStack(Items.POTION),Potions.WATER);
                player.setItemInHand(InteractionHand.MAIN_HAND,ItemUtils.createFilledResult(hand,player,water));
                player.awardStat(Stats.ITEM_USED.get(Items.GLASS_BOTTLE));
            }
            return true;
        }
        if(item.kind!=StreetDecor.Kind.WORK_STAND||!hand.isEmpty())return false;
        var store=StreetDecorStore.server(level);
        var access=ContainerLevelAccess.create(level,BlockPos.containing(item.foot.x(),item.foot.y(),item.foot.z()));
        player.openMenu(new SimpleMenuProvider((id,inv,user)->new CraftingMenu(id,inv,access){
            @Override public boolean stillValid(Player visitor){
                return visitor.level()==level&&visitor.distanceToSqr(item.foot.x(),item.foot.y(),item.foot.z())<=64
                        &&store.contains(item);
            }
        },Component.literal(item.kind.label)));
        player.awardStat(Stats.INTERACT_WITH_CRAFTING_TABLE);
        return true;
    }
    private StreetDecorAmenities(){}
}
