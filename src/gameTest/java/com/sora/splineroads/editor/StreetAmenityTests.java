package com.sora.splineroads.editor;

import java.util.UUID;
import com.mojang.authlib.GameProfile;
import com.sora.splineroads.graph.Point3;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.item.*;
import net.minecraft.world.item.alchemy.*;
import net.minecraft.world.level.GameType;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.gametest.*;

@GameTestHolder("splineroads")
@PrefixGameTestTemplate(false)
public final class StreetAmenityTests {
    @GameTest(template="flat_plot")
    public static void publicFountainAndWorkbench(GameTestHelper h){
        var level=h.getLevel();var store=StreetDecorStore.server(level);
        var player=FakePlayerFactory.get(level,new GameProfile(UUID.randomUUID(),"Amenities"));
        var at=h.absolutePos(new BlockPos(4,32,4));
        level.getChunkAt(at);player.moveTo(at.getX(),at.getY(),at.getZ());player.setGameMode(GameType.SURVIVAL);
        for(var kind:new StreetDecor.Kind[]{StreetDecor.Kind.DRINKING_FOUNTAIN,StreetDecor.Kind.WORK_STAND}){
            var place=new CompoundTag();place.put("Foot",GraphStorage.point(new Point3(at.getX()+1,at.getY(),at.getZ())));
            place.putString("Kind",kind.name());StreetDecorStore.command(player,place,new CompoundTag());
            var item=store.objects().stream().filter(d->d.kind==kind&&d.owner.equals(player.getUUID())).findFirst().orElseThrow();
            player.setItemInHand(InteractionHand.MAIN_HAND,ItemStack.EMPTY);
            if(kind==StreetDecor.Kind.DRINKING_FOUNTAIN){
                h.assertTrue(StreetDecorAmenities.interact(player,item),"turn on fountain");
                player.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(Items.GLASS_BOTTLE));
                h.assertTrue(StreetDecorAmenities.interact(player,item)&&player.getMainHandItem().is(Items.POTION)
                        &&PotionUtils.getPotion(player.getMainHandItem())==Potions.WATER,"fill one bottle with water");
                h.assertFalse(StreetDecorAmenities.interact(player,item),"a filled bottle cannot be filled again");
            }else{
                h.assertTrue(StreetDecorAmenities.interact(player,item)&&player.containerMenu instanceof CraftingMenu
                        &&player.containerMenu.stillValid(player),"open a functioning crafting grid");
                player.containerMenu.getSlot(1).set(new ItemStack(Items.OAK_LOG));player.containerMenu.slotsChanged(player.getInventory());
                h.assertTrue(player.containerMenu.getSlot(0).getItem().is(Items.OAK_PLANKS),"vanilla crafting recipe works");
            }
            var remove=new CompoundTag();remove.putUUID("Remove",item.id);StreetDecorStore.command(player,remove,new CompoundTag());
            if(kind==StreetDecor.Kind.WORK_STAND){
                h.assertFalse(player.containerMenu.stillValid(player),"removed workshop cannot be used");
                player.closeContainer();
                h.assertTrue(player.getInventory().contains(new ItemStack(Items.OAK_LOG)),"unspent crafting materials returned");
            }
        }
        h.succeed();
    }
}
