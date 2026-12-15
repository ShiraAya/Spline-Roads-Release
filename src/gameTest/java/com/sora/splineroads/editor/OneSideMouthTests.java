package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.gametest.framework.*;
import net.minecraftforge.gametest.*;

@GameTestHolder("splineroads") @PrefixGameTestTemplate(false)
public final class OneSideMouthTests {
    @GameTest(template="flat_plot")
    public static void sideStreetOpensNearCycleSeparator(GameTestHelper helper){
        checkSynthetic();helper.succeed();
    }
    static void checkSynthetic(){
        var standard=StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(s->s.id().equals("o6_green")).findFirst().orElseThrow();
        var bands=new ArrayList<>(standard.bands());
        for(boolean left:List.of(true,false)){
            var flow=left?CrossSection.Flow.REVERSE:CrossSection.Flow.FORWARD;
            var bed=StandardSections.band((left?"left":"right")+"_planting",CrossSection.Kind.PLANTING,CrossSection.Flow.NONE,1);
            var cycle=StandardSections.band((left?"left":"right")+"_cycle",CrossSection.Kind.CYCLE,flow,4);
            var walk=StandardSections.band((left?"left":"right")+"_walk",CrossSection.Kind.WALK,CrossSection.Flow.NONE,10);
            if(left){bands.addAll(0,List.of(walk,cycle,bed));}else{bands.addAll(List.of(bed,cycle,walk));}
        }
        var profile=new CrossSection("test_side_street",1,bands,false,Map.of());
        var owner=UUID.randomUUID();var center=new RoadGraph.Node(UUID.randomUUID(),new Point3(0,64,0),Map.of(),null,TrafficSignals.NONE,false,true,null,Map.of());
        for(int sign:List.of(-1,1)){
            var arms=List.of(FourthRoundTests.arm(center,-130,0,owner,profile),FourthRoundTests.arm(center,130,0,owner,profile),
                    FourthRoundTests.arm(center,sign*20,sign*130,owner,CrossSection.TWO_LANE));
            var idx=new SpatialRoads();for(var s:arms)idx.install(s);check(idx,idx.hub(center.id()));
        }
    }
    static void check(SpatialRoads index,RoadJunctions.Hub hub){
        var arms=hub.cuts().keySet().stream().map(id->RoadJunctions.Arm.at(index.get(id).segment(),hub.node())).toList();
        var branch=RoadJunctions.sideBranches(hub.node(),arms).get(0);
        int near=0,far=0,median=0;
        for(var arm:arms)if(arm!=branch){
            var s=arm.segment();double x=-s.edge().profile().width()/2;
            double at=Math.min(hub.cuts().get(s.edge().id())*.5,2);
            var row=arm.ribbon().station(arm.starts()?at:arm.ribbon().length()-at);
            for(var band:s.edge().profile().bands()){
                double center=x+band.width()/2;x+=band.width();
                if(band.kind()!=CrossSection.Kind.PLANTING)continue;
                var point=row.at(center);var top=point.add(new Point3(0,4,0));var down=new Point3(0,-1,0);
                boolean blocked=hub.boards().stream().filter(p->p.surface()==RoadFixtures.Surface.LEAVES||p.surface()==RoadFixtures.Surface.SOIL||p.surface()==RoadFixtures.Surface.CONCRETE)
                        .flatMap(p->p.collision().stream()).anyMatch(f->Double.isFinite(f.ray(top,down)));
                boolean dividing=Math.abs(center)<.51,open=!dividing&&RoadJunctions.onBranchSide(arm,center,branch);
                if(blocked==open)throw new AssertionError("Incorrect separator at "+point+" near="+open+" center="+center);
                if(open)near++;else if(dividing)median++;else far++;
            }
        }
        if(near!=2||far!=2||median!=2)throw new AssertionError("Expected near, far and central separator on each arm");
        if(hub.turns().stream().anyMatch(t->!Set.of("直行","右转").contains(t.movement())))throw new AssertionError("Inaccessible turns across the median");
        if(hub.furniture().isEmpty()||hub.paint().stream().noneMatch(p->p.kind()==JunctionMarkings.Kind.ARROW))throw new AssertionError("Missing approach furniture or arrows");
    }
}

