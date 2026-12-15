package com.sora.splineroads.editor;

import com.mojang.authlib.GameProfile;
import com.sora.splineroads.graph.Point3;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.*;
import net.minecraft.world.phys.*;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.gametest.*;

@GameTestHolder("sr_surface_feedback")
@PrefixGameTestTemplate(false)
public final class BusShelterSupportTests {
    @GameTest(template="flat_plot",timeoutTicks=250)
    public static void shelterSupportsArePhysicalAndOldSavesRegenerateThem(GameTestHelper h){
        var level=h.getLevel();var base=h.absolutePos(new BlockPos(4,100,4)).offset(-3500,0,-3500);
        var player=FakePlayerFactory.get(level,new GameProfile(UUID.randomUUID(),"SRShelter"));
        player.moveTo(base.getX(),base.getY(),base.getZ());
        for(int x=(base.getX()-16)>>4;x<=(base.getX()+32)>>4;x++)for(int z=(base.getZ()-16)>>4;z<=(base.getZ()+16)>>4;z++)level.getChunk(x,z);
        var store=StreetDecorStore.server(level);var placed=new ArrayList<StreetDecor>();var legacyRows=new ListTag();
        for(int rotation:new int[]{0,7}){
            var foot=new Point3(base.getX()+.25+(rotation==0?0:12),base.getY()+.1,base.getZ()+.4);
            var request=EditorNetwork.message("streetDecor");request.put("Foot",GraphStorage.point(foot));
            request.putString("Kind",StreetDecor.Kind.BUS_SHELTER.name());request.putInt("Rotation",rotation);
            StreetDecorStore.command(player,request,new CompoundTag());
            var item=store.objects().stream().filter(d->d.owner.equals(player.getUUID())&&d.foot.equals(foot)).findFirst().orElseThrow();placed.add(item);
            for(var point:supportPoints(item)){
                var box=AABB.ofSize(point,.01,.01,.01);
                h.assertTrue(level.getBlockState(BlockPos.containing(point)).isAir(),"Support verification must not be supplied by a native block");
                h.assertTrue(level.getBlockCollisions(player,box).iterator().hasNext(),"Installed shelter support must have actual world collision at rotation "+rotation);
            }
            // Existing saves contain only placement fields; no migration or stored
            // replacement model is needed to rebuild the repaired support geometry.
            var row=GraphStorage.point(item.foot);row.putUUID("Id",item.id);row.putUUID("Owner",item.owner);
            row.putString("Kind",item.kind.name());row.putInt("Rotation",item.rotation);legacyRows.add(row);
        }
        var legacy=new CompoundTag();legacy.put("Facilities",legacyRows);
        var loaded=StreetDecorStore.read(legacy);
        for(var original:placed){
            var restored=loaded.objects().stream().filter(d->d.id.equals(original.id)).findFirst().orElseThrow();
            h.assertTrue(restored.owner.equals(original.owner)&&restored.foot.equals(original.foot)&&restored.rotation==original.rotation,
                    "Rebuilding shelter supports must retain original ownership and placement");
            h.assertTrue(restored.parts().equals(original.parts())&&restored.seats().equals(original.seats()),
                    "Old-format shelter save regenerates the same repaired model and existing seats");
            for(var point:supportPoints(restored)){
                var contacts=new ArrayList<VoxelShape>();restored.contacts(AABB.ofSize(point,.01,.01,.01),contacts);
                h.assertTrue(!contacts.isEmpty(),"Old-format reload regenerates the support contacts as well");
            }
            var remove=EditorNetwork.message("streetDecor");remove.putUUID("Remove",original.id);
            StreetDecorStore.command(player,remove,new CompoundTag());
            for(var point:supportPoints(original))h.assertFalse(level.getBlockCollisions(player,AABB.ofSize(point,.01,.01,.01)).iterator().hasNext(),
                    "Removing a shelter must remove its repaired support contacts");
        }
        h.succeed();
    }
    private static List<Vec3> supportPoints(StreetDecor item){
        return List.of(world(item,-1.22,.66,.55),world(item,-.13,.66,.55),world(item,.35,.97,.725),world(item,.35,1.64,.725));
    }
    private static Vec3 world(StreetDecor item,double x,double y,double z){
        double angle=Math.toRadians(item.rotation*15),c=Math.rint(Math.cos(angle)*1e10)/1e10,s=Math.rint(Math.sin(angle)*1e10)/1e10;
        return new Vec3(item.foot.x()+x*c-z*s,item.foot.y()+y,item.foot.z()+x*s+z*c);
    }
}
