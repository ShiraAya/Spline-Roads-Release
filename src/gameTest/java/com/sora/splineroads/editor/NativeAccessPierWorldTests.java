package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraftforge.gametest.*;

/** Reproduce the actual SpatialRoads validator rejecting an untouched automatic
 * bridge column when the lower road receives a single-lane native access. */
@GameTestHolder("sr_free_ramp") @PrefixGameTestTemplate(false)
public final class NativeAccessPierWorldTests {
    @GameTest(template="flat_plot",batch="native_access_pier",timeoutTicks=400)
    public static void installedNativeMedianStillProvidesRealBearing(GameTestHelper h){
        BridgeWorldTests.nativeMedianCarriesTheWholeBridgeFoot(h);
    }

    @GameTest(template="flat_plot",batch="native_access_pier",timeoutTicks=200)
    public static void replacementFoundationUsesOnlyTheCommittedRoads(GameTestHelper h){
        var level=h.getLevel();var store=GraphStorage.in(level);var owner=UUID.randomUUID();
        var origin=h.absolutePos(BlockPos.ZERO).offset(17400,0,16400);
        var center=new Point3(origin.getX()+.25,level.getMinBuildHeight()+12.25,origin.getZ()+.25);
        var median=section("o6_green");var single=section("o1_one");
        // A replacement can split the old host into new edge IDs. Its old
        // refuge must not remain a second bearing plane during commit checks.
        var old=road(owner,center.add(new Point3(-12,-.1,0)),center.add(new Point3(12,-.1,0)),median,RoadGraph.Structure.GROUND);
        var replacement=road(owner,center.add(new Point3(-12,0,0)),center.add(new Point3(12,0,0)),median,RoadGraph.Structure.GROUND);
        var upper=road(owner,center.add(new Point3(-12,10,0)),center.add(new Point3(12,10,0)),single,RoadGraph.Structure.ELEVATED);
        var row=replacement.ribbon().station(12);
        var pier=new BridgePiers.Pier(12,center.add(new Point3(0,9.5,0)),center.y(),row.rightX(),row.rightZ(),2,true);
        upper=new RoadGraph.Segment(upper.start(),upper.end(),upper.edge().withSupports(new BridgePiers.Layout(true,List.of(pier))));
        store.graph.insert(store.graph.revision(),old);store.spatial.install(old);
        try{
            var change=new EditHistory.Change(UUID.randomUUID(),List.of(old),List.of(replacement,upper));
            var geometry=change.after().stream().map(SpatialRoads.Geometry::of).toList();
            boolean reproduced=false;
            try{BridgeFoundations.verify(level,geometry,List.of());}
            catch(IllegalStateException expected){reproduced=expected.getMessage().contains("桥墩原生路面基础");}
            h.assertTrue(reproduced,"retired host did not reproduce the duplicate native-bearing plane");
            BridgeFoundations.verify(level,change,geometry);
            // Deleting the replacement's real refuge cannot borrow the same
            // retired host that the transaction is about to remove.
            var deleted=new EditHistory.Change(UUID.randomUUID(),List.of(old),List.of(upper));
            boolean rejected=false;
            try{BridgeFoundations.verify(level,deleted,List.of(SpatialRoads.Geometry.of(upper)));}
            catch(IllegalStateException expected){rejected=expected.getMessage().contains("桥墩");}
            h.assertTrue(rejected,"removed native foundation was accepted through a retired host");
            System.out.println("NATIVE_FOUNDATION_REPLACEMENT stalePlaneReproduced=true committedSeatAccepted=true missingSeatRejected=true");
        }finally{
            store.graph.remove(store.graph.revision(),old.edge().id(),owner);store.spatial.remove(old.edge().id());
        }
        h.succeed();
    }
    @GameTest(template="flat_plot",batch="native_access_pier",timeoutTicks=600)
    public static void nativeAccessPreservesExistingMedianPierAndRejectsTrafficPier(GameTestHelper h){
        var level=h.getLevel();var origin=h.absolutePos(BlockPos.ZERO).offset(16800,0,16400);
        var base=new Point3(origin.getX()+.25,level.getMinBuildHeight()+12,origin.getZ()+.25);
        var owner=UUID.randomUUID();var ground=section("o6_green");var single=section("o1_one");
        var host=road(owner,base.add(new Point3(-120,0,0)),base.add(new Point3(180,0,0)),ground,RoadGraph.Structure.GROUND);
        var target=road(owner,base.add(new Point3(65,10,0)),base.add(new Point3(150,10,0)),single,RoadGraph.Structure.ELEVATED);
        var landing=DrawnAccess.landing(host,120,single,false);var start=new RoadGraph.Node(UUID.randomUUID(),landing);
        var curve=RoadCurve.line(landing,target.start().position());
        var link=new RoadGraph.Segment(start,target.start(),new RoadGraph.Edge(UUID.randomUUID(),owner,start.id(),target.start().id(),curve.out(),curve.in(),single,5,RoadGraph.Structure.AUTO));
        var changed=DrawnAccess.plan(List.of(host),host,120,target,target.start().id(),List.of(link),owner,CrossSection.Flow.FORWARD);
        SpatialRoads.Geometry nativeHost=null;RoadRibbon.Station seat=null;double floor=Double.NaN;
        findSeat:for(var road:changed){
            if(road.edge().form()==null||road.edge().form().kind()!=RoadForm.Kind.ACCESS_HOST||road.ribbon().length()<4)continue;
            var g=SpatialRoads.Geometry.of(road);
            // Native mouths can cut through the midpoint of a work piece.
            // Select a physically intact refuge along its actual clipped deck.
            for(double at=2;at<g.ribbon().length()-2;at+=2){
                var row=g.ribbon().station(at);
                double height=BridgePiers.seatHeight(row.center().add(new Point3(0,16,0)),1.5,g.decks(),row.rightX(),row.rightZ());
                if(Double.isFinite(height)){nativeHost=g;seat=row;floor=height;break findSeat;}
            }
        }
        h.assertTrue(nativeHost!=null,"native access fixture lacks an untouched central green refuge");
        var upper=road(owner,host.start().position().add(new Point3(0,16,0)),host.end().position().add(new Point3(0,16,0)),single,RoadGraph.Structure.ELEVATED);
        var pier=new BridgePiers.Pier(Gantries.project(upper.ribbon(),seat.center()),seat.center().add(new Point3(0,15.5,0)),floor,seat.rightX(),seat.rightZ(),2,true);
        upper=new RoadGraph.Segment(upper.start(),upper.end(),upper.edge().withSupports(new BridgePiers.Layout(true,List.of(pier))));
        var index=new SpatialRoads();index.install(host);index.install(upper);
        var oldDecks=nativeHost.segment().edge().surfaceForm().decks(nativeHost.segment().start().position(),5);
        var missing=SpatialRoads.Geometry.withDecks(nativeHost,oldDecks);boolean reproduced=false;
        try{index.validate(missing,Set.of(host.edge().id()));}
        catch(RoadEnvelope.Conflict expected){reproduced=expected.getMessage().contains("自动桥墩");}
        h.assertTrue(reproduced,"raw saved surface did not reproduce the reported automatic-pier error");
        index.validate(nativeHost,Set.of(host.edge().id()));
        // Retain the actual protection: moving that same column into a surviving
        // traffic lane must still produce a real clearance/overlap refusal.
        var lane=LaneTapers.lanes(nativeHost.segment().edge().profile()).stream()
                .filter(l->l.flow()==CrossSection.Flow.REVERSE).findFirst().orElseThrow();
        var at=seat.at(lane.center());
        var badPier=new BridgePiers.Pier(pier.station(),new Point3(at.x(),pier.soffit().y(),at.z()),floor,seat.rightX(),seat.rightZ(),2,true);
        var bad=new RoadGraph.Segment(upper.start(),upper.end(),upper.edge().withSupports(new BridgePiers.Layout(true,List.of(badPier))));
        index.install(bad);boolean rejected=false;
        try{index.validate(nativeHost,Set.of(host.edge().id()));}catch(RoadEnvelope.Conflict expected){rejected=true;}
        h.assertTrue(rejected,"real traffic-lane pier overlap was silently exempted");
        index.close();
        System.out.println("NATIVE_ACCESS_PIER reproduced=true intactMedianAccepted=true trafficLaneRejected=true");h.succeed();
    }
    private static CrossSection section(String id){return StandardSections.ALL.stream().map(StandardSections.Preset::section)
            .filter(s->s.id().equals(id)).findFirst().orElseThrow().withLighting(StreetLights.Config.OFF);}
    private static RoadGraph.Segment road(UUID owner,Point3 a,Point3 b,CrossSection p,RoadGraph.Structure kind){
        var start=new RoadGraph.Node(UUID.randomUUID(),a);var end=new RoadGraph.Node(UUID.randomUUID(),b);var c=RoadCurve.line(a,b);
        return new RoadGraph.Segment(start,end,new RoadGraph.Edge(UUID.randomUUID(),owner,start.id(),end.id(),c.out(),c.in(),p,5,kind));
    }
    private NativeAccessPierWorldTests(){}
}
