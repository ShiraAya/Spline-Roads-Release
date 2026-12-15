package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.gametest.framework.*;
import net.minecraftforge.gametest.*;

@GameTestHolder("splineroads") @PrefixGameTestTemplate(false)
public final class ClassicSignTests {
    @GameTest(template="flat_plot")
    public static void turnSignsFollowSavedFork(GameTestHelper helper){
        verify(false);verify(true);helper.succeed();
    }
    static void verify(boolean left){
        var center=new RoadGraph.Node(UUID.randomUUID(),new Point3(0,64,0));
        var owner=UUID.randomUUID();
        var profile=StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(s->s.id().equals("o6_green")).findFirst().orElseThrow();
        if(left)profile=StandardSections.mirror(profile);
        var roads=new ArrayList<RoadGraph.Segment>();
        for(var d:List.of(new int[]{100,50},new int[]{-100,-50},new int[]{-50,100},new int[]{50,-100})){
            var p=profile.withRoadName("道路"+roads.size());roads.add(FourthRoundTests.arm(center,d[0],d[1],owner,p));
        }
        var original=RoadJunctions.hub(center,roads);
        var choices=SlipTurns.choices(original,roads,left);require(choices.size()==4,"Missing turn choices");
        for(var choice:choices){
            var from=roads.stream().filter(s->s.edge().id().equals(choice.from())).findFirst().orElseThrow();
            var to=roads.stream().filter(s->s.edge().id().equals(choice.to())).findFirst().orElseThrow();
            var port=TrafficSignals.port(RoadJunctions.Arm.at(from,center));var target=TrafficSignals.port(RoadJunctions.Arm.at(to,center));
            var name=new JunctionFurniture.Key(port,JunctionFurniture.ROAD_NAME);var advance=new JunctionFurniture.Key(port,JunctionFurniture.ADVANCE);
            var delta=new Point3(.2,0,.1);var edited=center.withFurniture(name,new JunctionFurniture.Edit(delta,true,Map.of("road/main","滨河路")))
                .withFurniture(advance,new JunctionFurniture.Edit(new Point3(0,0,0),false,Map.of("arm:"+target+"/main","港口")));
            var arms=roads.stream().map(s->new RoadGraph.Segment(edited,s.end(),s.edge())).toList();
            var before=RoadJunctions.hub(edited,arms);var group=SlipTurns.plan(before,arms,choice,left,owner);
            var lane=group.stream().filter(s->s.edge().form().kind()==RoadForm.Kind.CLASSIC_TURN).findFirst().orElseThrow();
            var centerline=lane.ribbon().station(0);var index=new SpatialRoads();
            var saved=new ArrayList<>(group.stream().map(s->GraphStorage.readSegment(GraphStorage.writeSegment(s))).toList());
            Collections.shuffle(saved,new Random(51));for(var section:saved)index.install(section);
            var hub=index.hub(center.id());var small=sign(hub,name);var big=sign(hub,advance);
            require(small.edit().hidden()&&Collections.disjoint(hub.boards(),small.parts())&&small.words().get("road/main").equals("滨河路"),"Lost custom name or hidden mount");
            var offset=small.foot().sub(delta).sub(centerline.center());
            double lateral=Math.abs(offset.x()*centerline.rightX()+offset.z()*centerline.rightZ());
            require(lateral>lane.edge().form().rows().get(0).width()/2+.55,"Name post on turning pavement");
            var board=small.parts().get(1);var axis=board.b().sub(board.a());
            require(Math.abs(axis.x()*centerline.rightX()+axis.z()*centerline.rightZ())<.001,"Name board does not face traffic");
            require(big.foot().distance(center.position())>centerline.center().distance(center.position())+18,"Advance post is beyond turn decision");
            require(saved.stream().anyMatch(section->section.edge().form().faces().stream().filter(f->f.layer()==RoadForm.Layer.SOIL)
                    .anyMatch(f->{var o=section.start().position();var deck=new RoadEnvelope.Deck(o.add(f.a()),o.add(f.b()),o.add(f.c()),0,0);
                        double hit=deck.ray(big.foot().add(new Point3(0,1,0)),new Point3(0,-1,0));return hit>1&&hit<1.5;})),
                    "Advance sign must stand over the saved green median, not the outside roadside");
            require(big.fields().contains("arm:"+target+"/main")&&big.words().get("arm:"+target+"/main").equals("港口"),"Lost independent turn guide or custom destination");
            for(var section:saved)index.remove(section.edge().id());for(var section:arms)index.install(section);
            require(sign(index.hub(center.id()),name).foot().equals(sign(before,name).foot()),"Undo did not restore original seat");
        }
    }
    private static JunctionFurniture.Sign sign(RoadJunctions.Hub hub,JunctionFurniture.Key key){
        return hub.furniture().stream().filter(s->s.key().equals(key)).findFirst().orElseThrow();
    }
    private static void require(boolean valid,String message){if(!valid)throw new AssertionError(message);}
}

