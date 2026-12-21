package com.sora.splineroads.editor;

import com.sora.splineroads.graph.Point3;
import java.util.*;
import net.minecraft.core.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.*;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.*;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.phys.*;
import net.minecraft.world.phys.shapes.*;

/** State and geometry of a decorative placement. The paid item is kept only by the server. */
public final class DecorBlockSnapshot {
    private final CompoundTag state,item,displayItem,entity;
    private final BlockState renderState;
    final List<AABB> outline,collision;
    final double bottom;
    private DecorBlockSnapshot(CompoundTag state,CompoundTag item,CompoundTag displayItem,CompoundTag entity,List<AABB> outline,List<AABB> collision){
        this.state=state.copy();this.item=item.copy();
        renderState=NbtUtils.readBlockState(BuiltInRegistries.BLOCK.asLookup(),state);
        this.displayItem=modelStack(displayItem.getString("id"));
        this.entity=appearance(renderState,entity);
        this.outline=List.copyOf(outline);this.collision=List.copyOf(collision);
        bottom=outline.stream().mapToDouble(a->a.minY).min().orElse(0);
    }
    public BlockState state(){return renderState;}
    public String material(){return state.getString("Name");}
    public double bottom(){return bottom;}
    public ItemStack displayItem(){return new ItemStack(BuiltInRegistries.ITEM.get(ResourceLocation.parse(displayItem.getString("id"))));}
    public CompoundTag entityTag(){return entity.copy();}
    ItemStack paidItem(HolderLookup.Provider registries){return ItemStack.parseOptional(registries,item);}
    private static <T extends Comparable<T>> BlockState apply(BlockState state,Property<T> property,String text){
        var value=property.getValue(text);return value.isPresent()?state.setValue(property,value.get()):state;
    }
    private static BlockState placement(BlockItem item,BlockPlaceContext original){
        BlockPlaceContext context=original;
        try{
            var adjusted=item.updatePlacementContext(original);
            if(adjusted!=null)context=adjusted;
            var chosen=item.getPlacementState(context);
            if(chosen!=null)return chosen;
        }catch(RuntimeException ignored){/* Some items require a writable native cell. */}
        try{
            var chosen=item.getBlock().getStateForPlacement(context);
            if(chosen!=null)return chosen;
        }catch(RuntimeException ignored){/* Keep the registered decorative state available. */}
        return item.getBlock().defaultBlockState();
    }
    public static DecorBlockSnapshot capture(Player player,ItemStack stack,Point3 at){
        return capture(player,stack,((BlockItem)stack.getItem()).getBlock(),at);
    }
    public static DecorBlockSnapshot registered(Player player,Block block,Point3 at){
        return capture(player,new ItemStack(block),block,at);
    }
    private static DecorBlockSnapshot capture(Player player,ItemStack stack,Block block,Point3 at){
        var level=player.level();var pos=BlockPos.containing(at.x(),at.y()+1e-6,at.z());
        var unit=stack.copyWithCount(1);
        // The contact is the top face of the virtual support cell. Read real surrounding states
        // but never call place(), setBlock(), or use the player's original stack as the context item.
        var hit=new BlockHitResult(new Vec3(at.x(),pos.getY(),at.z()),Direction.UP,pos.below(),false);
        var ctx=new BlockPlaceContext(player,InteractionHand.MAIN_HAND,unit.copy(),hit){
            @Override public BlockPos getClickedPos(){return getHitResult().getBlockPos().above();}
            @Override public boolean replacingClickedOnBlock(){return false;}
        };
        BlockState state;
        if(unit.getItem() instanceof BlockItem item&&item.getBlock()==block)state=placement(item,ctx);
        else{
            try{state=block.getStateForPlacement(ctx);}catch(RuntimeException ex){state=null;}
            if(state==null)state=block.defaultBlockState();
        }
        var properties=unit.get(net.minecraft.core.component.DataComponents.BLOCK_STATE);
        if(properties!=null) state=properties.apply(state);
        List<AABB> outline,collision;
        try{outline=state.getShape(level,pos,CollisionContext.of(player)).toAabbs();}
        catch(RuntimeException ex){outline=List.of();}
        try{collision=state.getCollisionShape(level,pos,CollisionContext.of(player)).toAabbs();}
        catch(RuntimeException ex){collision=List.of();}
        if(outline.isEmpty())outline=collision.isEmpty()?List.of(new AABB(0,0,0,1,1,1)):collision;
        var full=level.isClientSide?new CompoundTag():(CompoundTag) unit.saveOptional(level.registryAccess());
        var model=modelStack(BuiltInRegistries.ITEM.getKey(unit.getItem()).toString());
        return new DecorBlockSnapshot(NbtUtils.writeBlockState(state),full,model,appearanceData(unit,level),outline,collision);
    }
    // Tracking gets a fresh, count-one fallback item. Serialising even a clean ItemStack
    // here could publish default capabilities attached by another mod.
    private static CompoundTag modelStack(String name){
        var key=ResourceLocation.tryParse(name);
        var result=new CompoundTag();
        result.putString("id",key!=null&&BuiltInRegistries.ITEM.containsKey(key)?key.toString():"minecraft:air");
        result.putByte("Count",(byte)1);
        return result;
    }
    private static CompoundTag appearanceData(ItemStack unit, Level level){
        var data=unit.getOrDefault(net.minecraft.core.component.DataComponents.BLOCK_ENTITY_DATA,net.minecraft.world.item.component.CustomData.EMPTY).copyTag();
        var layers=unit.get(net.minecraft.core.component.DataComponents.BANNER_PATTERNS);
        if(layers!=null) net.minecraft.world.level.block.entity.BannerPatternLayers.CODEC
            .encodeStart(level.registryAccess().createSerializationContext(NbtOps.INSTANCE),layers).result()
            .ifPresent(patterns->data.put("patterns",patterns));
        return data;
    }
    private static CompoundTag appearance(BlockState state,CompoundTag source){
        var result=new CompoundTag();
        if(source==null)return result;
        if(state.getBlock() instanceof AbstractBannerBlock){
            var patterns=new ListTag();
            var input=source.getList("patterns",Tag.TAG_COMPOUND);
            for(int i=0;i<Math.min(16,input.size());i++){
                var row=input.getCompound(i);
                var dye=DyeColor.byName(row.getString("color"),null);
                var key=ResourceLocation.tryParse(row.getString("pattern"));
                if(dye==null||key==null||key.toString().length()>128)continue;
                var entry=new CompoundTag();entry.putString("pattern",key.toString());
                entry.putString("color",dye.getSerializedName());patterns.add(entry);
            }
            if(!patterns.isEmpty())result.put("patterns",patterns);
        }else if(state.getBlock() instanceof SignBlock){
            for(String side:List.of("front_text","back_text")){
                var sign=source.getCompound(side);
                var lines=sign.getList(sign.contains("filtered_messages")?"filtered_messages":"messages",Tag.TAG_STRING);
                if(lines.size()!=4)continue;
                var text=new CompoundTag();var messages=new ListTag();
                for(int i=0;i<4;i++)messages.add(StringTag.valueOf(literalLine(lines.getString(i))));
                text.put("messages",messages);
                var dye=DyeColor.byName(sign.getString("color"),null);
                if(dye!=null)text.putString("color",dye.getSerializedName());
                if(sign.contains("has_glowing_text",Tag.TAG_BYTE))text.putBoolean("has_glowing_text",sign.getBoolean("has_glowing_text"));
                result.put(side,text);
            }
        }
        return result;
    }
    // Rich component metadata (events, selectors, NBT paths, etc.) has no place in
    // observer packets. Publish only literal sign text, never the original JSON.
    private static String literalLine(String json){
        String line="";
        if(json.length()<=4096)try{
            var component=com.google.gson.JsonParser.parseString(json);
            var value=component.isJsonObject()?component.getAsJsonObject().get("text"):component;
            if(value!=null&&value.isJsonPrimitive()&&value.getAsJsonPrimitive().isString())line=value.getAsString();
        }catch(com.google.gson.JsonParseException ignored){}
        return new com.google.gson.JsonPrimitive(line).toString();
    }
    private static ListTag boxes(List<AABB> boxes){
        var list=new ListTag();for(var b:boxes){var row=new ListTag();for(double v:new double[]{b.minX,b.minY,b.minZ,b.maxX,b.maxY,b.maxZ})row.add(DoubleTag.valueOf(v));list.add(row);}return list;
    }
    private static List<AABB> boxes(ListTag list){
        var result=new ArrayList<AABB>();for(var value:list){
            var b=(ListTag)value;if(b.size()==6)result.add(new AABB(b.getDouble(0),b.getDouble(1),b.getDouble(2),b.getDouble(3),b.getDouble(4),b.getDouble(5)));
        }return result;
    }
    CompoundTag save(boolean inventory){
        var t=new CompoundTag();t.put("State",inventory?state.copy():NbtUtils.writeBlockState(renderState));t.put("ModelItem",displayItem.copy());
        if(inventory)t.put("PaidItem",item.copy());if(!entity.isEmpty())t.put("Entity",entity.copy());
        t.put("Outline",boxes(outline));t.put("Collision",boxes(collision));return t;
    }
    static DecorBlockSnapshot read(CompoundTag t){
        // Previous saves may contain unfiltered rendering subtrees. Rebuild them on load,
        // including undo history. Keep the original paid stack opaque to preserve missing mods.
        var paid=t.getCompound("PaidItem");
        var source=paid.getCompound("tag");
        return new DecorBlockSnapshot(t.getCompound("State"),paid,paid.contains("id")?paid:t.getCompound("ModelItem"),
            source.contains("BlockEntityTag",Tag.TAG_COMPOUND)?source.getCompound("BlockEntityTag"):t.getCompound("Entity"),
            boxes(t.getList("Outline",Tag.TAG_LIST)),boxes(t.getList("Collision",Tag.TAG_LIST)));
    }
    AABB world(AABB b,Point3 foot,int rotation){
        double x=b.minX-.5,z=b.minZ-.5,X=b.maxX-.5,Z=b.maxZ-.5;
        return (switch(rotation/6){
            case 1->new AABB(z,b.minY,-X,Z,b.maxY,-x);
            case 2->new AABB(-X,b.minY,-Z,-x,b.maxY,-z);
            case 3->new AABB(-Z,b.minY,x,-z,b.maxY,X);
            default->new AABB(x,b.minY,z,X,b.maxY,Z);
        }).move(foot.x(),foot.y()-bottom,foot.z());
    }
}
