package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.gametest.*;

@GameTestHolder("sr_surface_feedback")
@PrefixGameTestTemplate(false)
public final class FacilityPoseWorldTests {
    @GameTest(template="flat_plot",timeoutTicks=350)
    public static void standardSignMovesRotatesAndUndoes(GameTestHelper h){
        var level=h.getLevel();var store=GraphStorage.in(level);
        var base=h.absolutePos(new BlockPos(4,82,4)).offset(-900,0,900);
        double x=base.getX()+.5,y=base.getY(),z=base.getZ()+.5;
        var player=net.minecraftforge.common.util.FakePlayerFactory.get(level,new com.mojang.authlib.GameProfile(UUID.randomUUID(),"SRPose"));player.moveTo(x,y,z);
        for(int cx=(base.getX()-64)>>4;cx<=((base.getX()+64)>>4);cx++)for(int cz=(base.getZ()-64)>>4;cz<=((base.getZ()+64)>>4);cz++)level.getChunk(cx,cz);
        var road=JunctionWorldTests.street(player.getUUID(),x-18,y,z,x+18,y,z);
        var original=new Gantries.Gantry(UUID.randomUUID(),new Point3(x,y,z),5.6,Gantries.Kind.SIGN,false,"港区","Port",256);
        road=new RoadGraph.Segment(road.start(),road.end(),road.edge().withGantries(List.of(original)));
        EditorServer.finish(player,EditorServer.candidate(player,store,SpatialRoads.Geometry.of(road)),store,new CompoundTag());
        var request=new CompoundTag();request.putString("Op","rampSign");request.putUUID("FixtureId",original.id());
        var rows=new ListTag();var row=new CompoundTag();row.putUUID("Id",road.edge().id());row.putLong("Version",store.graph.versionOf(road.edge().id()));rows.add(row);request.put("Selected",rows);
        var shift=new Point3(2,3,24);request.put("Shift",GraphStorage.point(shift));request.putInt("Rotation",6);
        var proposal=EditorServer.changes(player,store,request);
        h.assertTrue(store.graph.segment(road.edge().id()).edge().gantries().get(0).pose().equals(FacilityTransform.Pose.IDENTITY),"Pose preview cannot mutate installed sign");
        var changed=proposal.after().get(0).edge().gantries().get(0);
        h.assertTrue(changed.pose().offset().equals(shift)&&changed.pose().rotation()==6&&changed.text().equals("港区"),"Common fixture selection must support standard signs without losing words");
        var geometry=EditorServer.validateChange(player,store,proposal);
        EditorServer.applyChange(player,store,store.graph.revision(),proposal,geometry);store.history.record(player.getUUID(),proposal);EditorServer.checkpoint(player,proposal);
        var saved=GraphStorage.read(store.save(new CompoundTag()));
        h.assertTrue(saved.graph.segment(road.edge().id()).edge().gantries().get(0).pose().equals(changed.pose()),"Applied sign rotation and lift survive world save");
        var undo=store.history.pending(player.getUUID(),true);
        EditorServer.applyChange(player,store,store.graph.revision(),undo,EditorServer.validateChange(player,store,undo));store.history.applied(player.getUUID(),true);EditorServer.checkpoint(player,undo);
        h.assertTrue(store.graph.segment(road.edge().id()).edge().gantries().get(0).equals(original),"Undo restores original sign pose and text together");
        h.succeed();
    }
    @GameTest(template="flat_plot",timeoutTicks=300)
    public static void nearestSurfaceAndPosePersistence(GameTestHelper h){
        var level=h.getLevel();var store=GraphStorage.in(level);
        var base=h.absolutePos(new BlockPos(3,44,3)).offset(-600,0,600);
        double x=base.getX()+.5,y=base.getY(),z=base.getZ()+.5;
        for(int cx=(base.getX()-32)>>4;cx<=((base.getX()+32)>>4);cx++)for(int cz=(base.getZ()-32)>>4;cz<=((base.getZ()+32)>>4);cz++)level.getChunk(cx,cz);
        level.setBlock(base,Blocks.SMOOTH_STONE_SLAB.defaultBlockState(),3);
        var foot=new Point3(x,y+2,z);var nativeSurface=FacilitySurface.below(level,foot,y+2);
        h.assertTrue(nativeSurface!=null&&Math.abs(nativeSurface.y()-(y+.5))<1e-7,"Native slab must snap to its half-block surface");
        var embeddedSlab=FacilitySurface.snap(level,new Point3(x,y+.25,z),y+.25);
        h.assertTrue(embeddedSlab!=null&&Math.abs(embeddedSlab.y()-(y+.5))<1e-7,"A rotated support inside a native slab must rise to its top");
        level.setBlock(base.above(),Blocks.SMOOTH_STONE_SLAB.defaultBlockState(),3);
        var belowSlab=FacilitySurface.snap(level,new Point3(x,y+.75,z),y+.75);
        h.assertTrue(belowSlab!=null&&Math.abs(belowSlab.y()-(y+.5))<1e-7,"Native overhead slab across an air gap cannot steal surface snap");
        level.setBlock(base.above(),Blocks.AIR.defaultBlockState(),3);
        var lower=JunctionWorldTests.street(UUID.randomUUID(),x-8,y+3.25,z,x+8,y+3.25,z);
        var upper=JunctionWorldTests.street(UUID.randomUUID(),x-8,y+9.5,z,x+8,y+9.5,z);
        store.spatial.install(lower);store.spatial.install(upper);
        var low=FacilitySurface.below(level,foot,y+5);var high=FacilitySurface.below(level,foot,y+12);
        h.assertTrue(low!=null&&Math.abs(low.y()-(y+3.25))<1e-6,"Lower deck must be selected when upper deck is above the placement plane");
        h.assertTrue(high!=null&&Math.abs(high.y()-(y+9.5))<1e-6,"Topmost surface below the placement plane must win");
        var embeddedDeck=FacilitySurface.snap(level,new Point3(x,y+3.1,z),y+3.1);
        h.assertTrue(embeddedDeck!=null&&Math.abs(embeddedDeck.y()-(y+3.25))<1e-7,"A support inside a raised road slab must rise to its actual top");
        var curbProfile=new CrossSection("contact_curb",1,List.of(
            StandardSections.band("motor",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4),
            StandardSections.band("curb",CrossSection.Kind.CURB,CrossSection.Flow.NONE,.5)));
        var curbRoad=JunctionWorldTests.street(UUID.randomUUID(),x-8,y+3.25,z+12,x+8,y+3.25,z+12);
        curbRoad=new RoadGraph.Segment(curbRoad.start(),curbRoad.end(),curbRoad.edge().withProfile(curbProfile));store.spatial.install(curbRoad);
        var curbContact=FacilitySurface.snap(level,new Point3(x,y+3.3,z+14),y+3.3);
        h.assertTrue(curbContact!=null&&Math.abs(curbContact.y()-(y+3.45))<1e-7,"A support rotated into a raised curb must land on curb top");
        store.spatial.remove(curbRoad.edge().id());
        var closeUpper=JunctionWorldTests.street(UUID.randomUUID(),x-8,y+4.0,z,x+8,y+4.0,z);
        store.spatial.install(closeUpper);
        var belowCloseDeck=FacilitySurface.snap(level,new Point3(x,y+3.5,z),y+3.5);
        h.assertTrue(belowCloseDeck!=null&&Math.abs(belowCloseDeck.y()-(y+3.25))<1e-7,"Even a nearby upper deck across an air gap must not capture the lower support");
        store.spatial.remove(closeUpper.edge().id());
        var pose=new FacilityTransform.Pose(new Point3(4,2,-3),29);
        var gantry=new Gantries.Gantry(UUID.randomUUID(),new Point3(x,y+3.25,z),5.6,Gantries.Kind.SIGN,false,"测试路","Test",256).withPose(pose);
        h.assertTrue(GraphStorage.gantry(GraphStorage.gantry(gantry)).equals(gantry),"Gantry pose/text must survive NBT round trip");
        var old=GraphStorage.gantry(gantry);old.remove("Pose");
        h.assertTrue(GraphStorage.gantry(old).pose().equals(FacilityTransform.Pose.IDENTITY),"Old gantry saves must keep identity pose");
        var edit=new JunctionFurniture.Edit(new Point3(1,2,3),false,Map.of("road/main","路名"),-1);
        h.assertTrue(GraphStorage.fixtureEdit(GraphStorage.fixtureEdit(edit)).equals(edit),"Junction sign and light rotation must survive save");
        var legacy=GraphStorage.fixtureEdit(edit);legacy.remove("Rotation");
        h.assertTrue(GraphStorage.fixtureEdit(legacy).rotation()==0,"Legacy junction save stays at original orientation");
        store.spatial.remove(lower.edge().id());store.spatial.remove(upper.edge().id());
        level.setBlock(base,Blocks.AIR.defaultBlockState(),3);h.succeed();
    }
}
