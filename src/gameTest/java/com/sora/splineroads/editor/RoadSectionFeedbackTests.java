package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.gametest.framework.*;
import net.minecraftforge.gametest.*;

@GameTestHolder("sr_surface_feedback") @PrefixGameTestTemplate(false)
public final class RoadSectionFeedbackTests {
    @GameTest(template="flat_plot")
    public static void curbAndEmergencyRoundTrip(GameTestHelper helper){
        for(var mode:StandardSections.Roadside.values()){
            var base=StandardSections.roadside(CrossSection.TWO_LANE,mode);var bands=new ArrayList<>(base.bands());
            bands.add(0,StandardSections.Component.EMERGENCY.create("emergency",CrossSection.RoadClass.ORDINARY));
            var profile=new CrossSection("saved_components",3,bands).withRoadName("测试路");
            var tag=new CompoundTag();GraphStorage.writeProfile(tag,profile);var saved=GraphStorage.readProfile(tag);
            require(saved.equals(profile),"New curb/emergency components lost material, height or type in profile storage");
            var start=new RoadGraph.Node(UUID.randomUUID(),new Point3(40,90,40));var end=new RoadGraph.Node(UUID.randomUUID(),new Point3(120,94,60));
            var curve=RoadCurve.line(start.position(),end.position());
            var road=new RoadGraph.Segment(start,end,new RoadGraph.Edge(UUID.randomUUID(),new UUID(0,1),start.id(),end.id(),curve.out(),curve.in(),saved,5));
            var restored=GraphStorage.readSegment(GraphStorage.writeSegment(road));
            require(restored.equals(road),"Road save/load changed the new section geometry");
            var index=new SpatialRoads();index.install(restored);
            var mesh=index.get(restored.edge().id());
            require(mesh!=null&&mesh.segment().edge().profile().equals(profile),"Restored section did not enter spatial geometry");
            index.remove(restored.edge().id());
        }
        helper.succeed();
    }
    private static void require(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private RoadSectionFeedbackTests(){}
}
