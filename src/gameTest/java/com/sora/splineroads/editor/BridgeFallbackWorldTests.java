package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.gametest.*;

@GameTestHolder("splineroads")
@PrefixGameTestTemplate(false)
public final class BridgeFallbackWorldTests {
    private static RoadGraph.Segment road(UUID owner,Point3 center,Point3 direction,double halfLength,CrossSection profile,RoadGraph.Structure structure){
        var start=new RoadGraph.Node(UUID.randomUUID(),center.sub(direction.mul(halfLength)));
        var end=new RoadGraph.Node(UUID.randomUUID(),center.add(direction.mul(halfLength)));
        var curve=RoadCurve.line(start.position(),end.position());
        return new RoadGraph.Segment(start,end,new RoadGraph.Edge(UUID.randomUUID(),owner,start.id(),end.id(),curve.out(),curve.in(),profile,5,structure));
    }
    @GameTest(template="slope_plot",timeoutTicks=400)
    public static void ordinaryOverlaidBridgesFallBackToRotatedPortals(GameTestHelper h){
        var level=h.getLevel();var store=GraphStorage.in(level);var owner=UUID.randomUUID();
        var base=h.absolutePos(new BlockPos(0,0,0)).offset(-18000,0,18000);
        double floor=level.getMinBuildHeight()+4;
        var lowerProfile=StandardSections.divided(6,CrossSection.RoadClass.ORDINARY,"yellow").withLighting(StreetLights.Config.OFF);
        var upperProfile=StandardSections.divided(6,CrossSection.RoadClass.ORDINARY,"green").withLighting(StreetLights.Config.OFF);
        var sideProfile=new CrossSection("portal_side_obstacle",1,List.of(
                StandardSections.band("lane",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4)));
        for(int index=0;index<3;index++){
            double yaw=index==1?.61:.37;var forward=new Point3(Math.cos(yaw),0,Math.sin(yaw));
            var right=new Point3(-Math.sin(yaw),0,Math.cos(yaw));
            var origin=new Point3(base.getX()+index*160+.25,floor,base.getZ()+.25);
            var lower=road(owner,origin.add(new Point3(0,2,0)),forward,40,lowerProfile,RoadGraph.Structure.GROUND);
            var upper=road(owner,origin.add(new Point3(0,12,0)),forward,24,upperProfile,
                    index==1?RoadGraph.Structure.ELEVATED:RoadGraph.Structure.AUTO);
            var obstacles=new ArrayList<RoadGraph.Segment>();obstacles.add(lower);
            if(index==2)obstacles.add(road(owner,origin.add(right.mul(upperProfile.width()/2+1.4)).add(new Point3(0,2,0)),
                    forward,40,sideProfile,RoadGraph.Structure.GROUND));
            for(int x=(int)origin.x()-64;x<origin.x()+65;x+=8)for(int z=(int)origin.z()-64;z<origin.z()+65;z+=8)
                level.getChunk(x>>4,z>>4);
            var pos=new BlockPos.MutableBlockPos();
            for(int x=(int)origin.x()-64;x<origin.x()+65;x++)for(int z=(int)origin.z()-64;z<origin.z()+65;z++)
                level.setBlock(pos.set(x,(int)floor-1,z),Blocks.STONE.defaultBlockState(),2);
            for(var obstacle:obstacles){store.graph.insert(store.graph.revision(),obstacle);store.spatial.install(obstacle);}
            var result=BridgeFoundations.plan(level,store,new EditHistory.Change(UUID.randomUUID(),List.of(),List.of(upper))).after().get(0);
            var piers=result.edge().supports().piers();
            h.assertTrue(piers.size()==2,"普通叠层道路中柱无空间时应生成两处门式支撑：case "+index+" / "+piers);
            h.assertTrue(piers.stream().allMatch(p->p.rightFloor()!=null),"没有实际切换至跨越下层车道的双侧支撑");
            var decks=obstacles.stream().flatMap(s->SpatialRoads.Geometry.of(s).decks().stream()).toList();
            for(var pier:piers){
                h.assertTrue(Math.abs(pier.floor()-floor)<1e-7&&Math.abs(pier.rightFloor()-floor)<1e-7,"门式支撑未落地");
                for(var part:pier.parts())for(var face:part.collision())for(var deck:decks)
                    h.assertTrue(RoadEnvelope.check(face.asPier(),deck)==null,"备用立柱或横梁侵占下层行车净空");
                if(index==2){
                    var row=upper.ribbon().station(pier.station());
                    var feet=pier.foundations();var left=feet.get(0).sub(row.center());var other=feet.get(1).sub(row.center());
                    double leftReach=-(left.x()*row.rightX()+left.z()*row.rightZ());
                    double rightReach=other.x()*row.rightX()+other.z()*row.rightZ();
                    h.assertTrue(Math.abs(leftReach-upperProfile.width()/2-1.4)<1e-6&&rightReach>leftReach+2,
                            "单侧障碍应只外移该侧桥柱，另一侧保持原位置");
                }
            }
            BridgeFoundations.verify(level,List.of(SpatialRoads.Geometry.of(result)),List.of());
        }
        h.succeed();
    }
    private BridgeFallbackWorldTests(){}
}
