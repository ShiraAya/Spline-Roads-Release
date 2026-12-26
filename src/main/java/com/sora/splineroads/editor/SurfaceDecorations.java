package com.sora.splineroads.editor;

import com.sora.splineroads.graph.Point3;
import com.sora.splineroads.graph.ForceBuild;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** The selected block is copied into a facility at an explicitly surveyed pose. */
public final class SurfaceDecorations {
    public static String material(ItemStack held){
        if(held.isEmpty()||!(held.getItem() instanceof net.minecraft.world.item.BlockItem item))return "";
        return BuiltInRegistries.BLOCK.getResourceKey(item.getBlock()).map(k->k.location().toString()).orElse("");
    }
    public static boolean registered(String id){
        var key=ResourceLocation.tryParse(id);return key!=null&&BuiltInRegistries.BLOCK.containsKey(key);
    }
    public static Block block(String id){
        var key=ResourceLocation.tryParse(id);
        var value=key==null?Blocks.AIR:BuiltInRegistries.BLOCK.get(key);
        return key!=null&&key.equals(BuiltInRegistries.BLOCK.getKey(value))?value:Blocks.AIR;
    }
    /** The centre ray identifies the layer. Clip its actual triangles and
     * native shapes to the square base before seating its uphill edge. */
    public static Point3 seat(Level level,Point3 contact){
        return seat(level,contact,null,0);
    }
    public static Point3 seat(Level level,Point3 contact,DecorBlockSnapshot snapshot,int rotation){
        var center=FacilitySurface.below(level,contact,contact.y()+.003);
        if(center==null||Math.abs(center.y()-contact.y())>.005)return null;
        double y=center.y(),required=y;
        List<AABB> shapes=snapshot==null?List.of(new AABB(center.x()-.5,y,center.z()-.5,center.x()+.5,y+1,center.z()+.5)):
                snapshot.outline.stream().map(b->snapshot.world(b,center,rotation)).toList();
        for(var shape:shapes){
            var box=new AABB(shape.minX,y-.001,shape.minZ,shape.maxX,y+1,shape.maxZ).deflate(1e-7,0,1e-7);
            double top=ContinuousCollision.decorationTop(level,box,y);
            for(var pos:BlockPos.betweenClosed(BlockPos.containing(box.minX,box.minY-1,box.minZ),BlockPos.containing(box.maxX,box.maxY,box.maxZ))){
                if(!level.hasChunkAt(pos))return null;
                var state=level.getBlockState(pos);
                if(com.sora.splineroads.RoadCollisionBlocks.isDeck(state))continue;
                for(var local:state.getCollisionShape(level,pos).toAabbs()){
                    var world=local.move(pos);if(world.intersects(box))top=Math.max(top,world.maxY);
                }
            }
            required=Math.max(required,top-(shape.minY-y));
        }
        if(required-y>.4)return ForceBuild.enabled()?center:null;
        return new Point3(center.x(),required,center.z());
    }
    public static String support(Level level,Point3 contact,Point3 eye){
        String id=ContinuousCollision.decorationSupport(level,contact,eye);
        if(id!=null)return id;
        if(eye!=null&&eye.y()<=contact.y()+1e-6)return "";
        var pos=BlockPos.containing(contact.x(),contact.y()-.001,contact.z());
        return pos.asLong()+"/"+Block.getId(level.getBlockState(pos));
    }
    /** A missing-material removal made no exchange. Undo and redo must preserve
     * that fact even when the supplying mod has since been installed. */
    public record Edit(StreetDecor before,StreetDecor after,boolean noRefund){
        boolean custom(){return (before==null?after:before).kind==StreetDecor.Kind.CUSTOM;}
        Edit reverse(){return new Edit(after,before,noRefund);}
        CompoundTag save(){
            var tag=new CompoundTag();
            if(before!=null)tag.put("Before",StreetDecorStore.encode(before));
            if(after!=null)tag.put("After",StreetDecorStore.encode(after));
            if(noRefund)tag.putBoolean("NoRefund",true);
            return tag;
        }
        static Edit read(CompoundTag t){return new Edit(t.contains("Before")?StreetDecorStore.decode(t.getCompound("Before")):null,
            t.contains("After")?StreetDecorStore.decode(t.getCompound("After")):null,t.getBoolean("NoRefund"));}
    }
    static void command(ServerPlayer p,CompoundTag t,CompoundTag reply){
        var level=p.serverLevel();var store=StreetDecorStore.server(level);var graph=GraphStorage.in(level);
        var op=t.getString("Op");
        if(op.equals("undo")||op.equals("redo")){
            boolean undo=op.equals("undo");var change=graph.history.pending(p.getUUID(),undo);
            if(change.decoration()==null||change.decoration().custom()||graph.jobs.newerUnfinished(p.getUUID(),graph.history.latestUndoOrder(p.getUUID())))throw new IllegalArgumentException("最近一项不是贴面装饰");
            replay(p,graph,change,undo);reply.putString("Text",undo?"已撤销贴面装饰":"已重做贴面装饰");return;
        }
        StreetDecor before=null,after=null;
        if(op.equals("remove")){
            before=store.get(t.getUUID("Id"));
            if(before==null||before.kind!=StreetDecor.Kind.SURFACE_BLOCK)throw new IllegalArgumentException("装饰已移除");
        }else if(op.equals("place")){
            boolean fromRegistry=t.contains("Registry");
            if(fromRegistry&&(!p.isCreative()||!registered(t.getString("Registry"))))throw new IllegalArgumentException("需要创造模式和有效方块注册名");
            var id=fromRegistry?t.getString("Registry"):material(p.getMainHandItem());
            if(id.isEmpty()||!id.equals(t.getString("Block")))throw new IllegalArgumentException("请手持已注册的方块物品");
            var contact=GraphStorage.point(t.getCompound("Contact"));EditorServer.checkPoint(p,contact);
            var foot=GraphStorage.point(t.getCompound("Foot"));
            checkReach(p,contact);checkReach(p,foot);
            var snapshot=fromRegistry?DecorBlockSnapshot.registered(p,block(id),contact):DecorBlockSnapshot.capture(p,p.getMainHandItem(),contact);
            var seat=seat(level,contact,snapshot,t.getInt("Rotation"));
            var playerEye=p.getEyePosition();
            if(p.isCreative()&&!t.contains("View",net.minecraft.nbt.Tag.TAG_COMPOUND))throw new IllegalArgumentException("缺少放置视点");
            var eye=p.isCreative()?GraphStorage.point(t.getCompound("View")):new Point3(playerEye.x,playerEye.y,playerEye.z);
            var source=eye.distance(contact)>511?"":support(level,contact,eye);
            if(seat==null||source.isEmpty()||!source.equals(t.getString("Support"))||Math.abs(seat.x()-foot.x())>1e-5||Math.abs(seat.z()-foot.z())>1e-5||
                    (t.getBoolean("Manual")?foot.y()<seat.y()-1e-5:Math.abs(seat.y()-foot.y())>1e-5))
                throw new IllegalArgumentException("承托面已变化或装饰嵌入表面");
            after=StreetDecor.block(t.getUUID("Id"),p.getUUID(),foot,t.getInt("Rotation"),snapshot.material(),!p.isCreative(),contact.y(),t.getBoolean("Manual"),t.getString("Support"),snapshot,ForceBuild.enabled());
        }else throw new IllegalArgumentException("未知的贴面装饰操作");
        boolean missing=before!=null&&(!registered(before.material)||before.paid&&before.snapshot!=null&&before.snapshot.paidItem(p.registryAccess()).isEmpty());
        var edit=new Edit(before,after,missing);apply(p,edit,true);
        var empty=TerrainEdits.Ownership.EMPTY;
        graph.history.record(p.getUUID(),new EditHistory.Change(UUID.randomUUID(),List.of(),List.of(),empty,empty,empty,Set.of(),edit));graph.setDirty();
        reply.putString("Text",before==null?"已放置贴面装饰":missing?"已清除缺失材质装饰，无物品返还":"已拆除贴面装饰");
    }
    static void replay(ServerPlayer player,GraphStorage graph,EditHistory.Change change,boolean undo){
        // Removing a forced object can be an ordinary operation. Its inverse
        // must be able to restore the original, server-recorded placement.
        var target=change.decoration().after();
        try(var scope=ForceBuild.scope(change.forced()||target!=null&&target.forced)){
            if(change.decoration().custom())StreetDecorStore.replayCustom(player,change.decoration());
            else apply(player,change.decoration(),false);
            graph.history.applied(player.getUUID(),undo);graph.setDirty();EditorServer.checkpoint(player,change);
        }
    }
    private static void checkReach(ServerPlayer p,Point3 at){
        if(p.isCreative())return;
        var target=new Vec3(at.x(),at.y(),at.z());var eye=p.getEyePosition();double d=eye.distanceTo(target);
        if(d>p.blockInteractionRange()+.01)throw new IllegalArgumentException("装饰超出交互距离");
        if(d>.001){
            var hit=FacilitySurface.pointing(p.level(),eye,target.subtract(eye).normalize(),d,p);
            if(hit!=null&&eye.distanceTo(hit)<d-.03)throw new IllegalArgumentException("装饰被其他表面遮挡");
        }
    }
    private static void apply(ServerPlayer p,Edit edit,boolean first){
        var store=StreetDecorStore.server(p.serverLevel());var item=edit.before()!=null?edit.before():edit.after();
        if(item==null||item.kind!=StreetDecor.Kind.SURFACE_BLOCK||!p.mayBuild()||p.isSpectator())throw new IllegalArgumentException("不允许编辑装饰");
        if(!item.owner.equals(p.getUUID())&&!(p.isCreative()&&EditorServer.administrator(p)))throw new IllegalArgumentException("只能编辑自己的装饰");
        StreetDecorStore.checkArea(p,item);
        checkReach(p,new Point3(item.foot.x(),item.foot.y()+.5,item.foot.z()));
        var unit=item.snapshot==null?new ItemStack(block(item.material)):item.snapshot.paidItem(p.registryAccess());
        boolean exchange=item.paid&&!edit.noRefund();
        if(exchange&&(unit.isEmpty()||!registered(item.material)))
            throw new IllegalArgumentException("此历史操作需要原材料，请装回提供该方块的模组");
        var existing=store.get(item.id);
        if(edit.before()!=null){
            if(existing==null||!StreetDecorStore.encode(existing).equals(StreetDecorStore.encode(item)))throw new IllegalArgumentException("装饰状态已改变");
        }else{
            if(existing!=null||!ForceBuild.enabled()&&store.overlaps(item.bounds()))throw new IllegalArgumentException("这里已有设施");
            var level=p.serverLevel();
            if(!first){
                var contact=new Point3(item.foot.x(),item.supportY,item.foot.z());
                var support=seat(level,contact,item.snapshot,item.rotation);
                if(support==null||!item.support.equals(support(level,contact,null))||(item.manual?item.foot.y()<support.y()-1e-5:Math.abs(item.foot.y()-support.y())>1e-5))
                    throw new IllegalArgumentException("原承托面已变化，无法恢复装饰");
            }
            if(!ForceBuild.enabled())item.validatePlacement(shape->validateSpace(p,shape));
            if(exchange){
                ItemStack payment=first?p.getMainHandItem():p.getInventory().items.stream().filter(s->ItemStack.isSameItemSameComponents(s,unit)).findFirst().orElse(ItemStack.EMPTY);
                if(payment.isEmpty()||!ItemStack.isSameItemSameComponents(payment,unit))throw new IllegalArgumentException("需要 1 个原材料才能恢复装饰");
                payment.shrink(1);p.getInventory().setChanged();
            }
        }
        store.replace(p,edit.before(),edit.after());
        if(edit.before()!=null&&exchange)p.getInventory().placeItemBackInInventory(unit.copyWithCount(1));
    }
    private static void validateSpace(ServerPlayer p,AABB shape){
        var level=p.serverLevel();var body=shape.deflate(.00001);
        if(ContinuousCollision.decorationTop(level,body,body.minY)>body.minY||!level.isUnobstructed(null,net.minecraft.world.phys.shapes.Shapes.create(body)))
            throw new IllegalArgumentException("装饰和已有实体或表面重叠");
        for(var pos:BlockPos.betweenClosed(BlockPos.containing(body.minX,body.minY-1,body.minZ),BlockPos.containing(body.maxX,body.maxY,body.maxZ))){
            var state=level.getBlockState(pos);
            if(com.sora.splineroads.RoadCollisionBlocks.isDeck(state))continue;
            for(var local:state.getCollisionShape(level,pos).toAabbs())if(local.move(pos).intersects(body))
                throw new IllegalArgumentException("装饰和方块重叠");
        }
    }
    private SurfaceDecorations(){}
}
