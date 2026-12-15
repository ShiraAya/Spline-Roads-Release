package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.gametest.*;

/** A connected main road's old automatic column must not permanently block a new ramp. */
@GameTestHolder("sr_free_ramp") @PrefixGameTestTemplate(false)
public final class FreeformStructureWorldTests {
    @GameTest(template="flat_plot",batch="freeform5_structure",timeoutTicks=600)
    public static void hostBearingsAreReplannedAroundTheWholeNewRamp(GameTestHelper h){
        var level=h.getLevel();var store=GraphStorage.in(level);var owner=UUID.randomUUID();
        var origin=h.absolutePos(BlockPos.ZERO).offset(11800,0,12300);int floor=level.getMinBuildHeight()+5;
        var base=new Point3(origin.getX(),floor,origin.getZ());
        var a=new RoadGraph.Node(UUID.randomUUID(),base.add(new Point3(0,12,0)));
        var b=new RoadGraph.Node(UUID.randomUUID(),base.add(new Point3(180,12,0)));var curve=RoadCurve.line(a.position(),b.position());
        var profile=StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(p->p.id().equals("h3_one")).findFirst().orElseThrow().withLighting(StreetLights.Config.OFF);
        var oldPier=new BridgePiers.Pier(100,base.add(new Point3(100,12-RoadEnvelope.THICKNESS,0)),floor,0,1,12,false,(double)floor);
        var edge=new RoadGraph.Edge(UUID.randomUUID(),owner,a.id(),b.id(),curve.out(),curve.in(),profile,5,RoadGraph.Structure.ELEVATED)
                .withSupports(new BridgePiers.Layout(true,List.of(oldPier),List.of(new BridgePiers.Span(0,180,true,true)),0,180));
        var host=new RoadGraph.Segment(a,b,edge);var graph=new RoadGraph();graph.insert(0,host);
        var lane=LaneTapers.lanes(profile).stream().max(Comparator.comparingDouble(LaneTapers.Lane::center)).orElseThrow();
        var start=new TerminalSpec(TerminalKind.LANE_TAPER,edge.id(),edge.alignment(),36,lane.id(),1,TaperMode.AUXILIARY,32,14,host.ribbon().station(36).at(lane.center()),null);
        var draft=new FreeRampDraft(UUID.randomUUID(),start,TerminalSpec.free(base.add(new Point3(160,3,15))),
                List.of(new RampWaypoint(base.add(new Point3(100,3,12)),ElevationMode.LOCKED_Y,1)),RampOptions.standardSection(),RoadGraph.Structure.AUTO,5,false,false);
        var plan=FreeRampPlanner.plan(graph,owner,draft);
        var ramps=plan.after().stream().filter(s->s.edge().alignment().equals(draft.alignmentId())).toList();
        var rampDecks=ramps.stream().flatMap(s->RoadEnvelope.decks(s.ribbon(),s.edge().profile(),5).stream()).toList();
        h.assertTrue(oldPier.parts().stream().flatMap(p->p.collision().stream()).anyMatch(f->rampDecks.stream().anyMatch(d->RoadEnvelope.check(f.asPier(),d)!=null)),"fixture did not actually put the old column through the ramp");
        h.assertTrue(plan.before().contains(host),"host support change was omitted from undo/ownership transaction");
        h.assertTrue(plan.after().stream().filter(s->s.edge().alignment().equals(edge.alignment())).anyMatch(s->!s.edge().supports().resolved()),"connected host retained its stale columns");
        for(int x=origin.getX()-32;x<=origin.getX()+212;x+=8)for(int z=origin.getZ()-40;z<=origin.getZ()+64;z+=8)level.getChunk(x>>4,z>>4);
        for(int x=origin.getX()-28;x<=origin.getX()+208;x++)for(int z=origin.getZ()-32;z<=origin.getZ()+48;z++)
            level.setBlock(new BlockPos(x,floor-1,z),Blocks.STONE.defaultBlockState(),2);
        store.graph.insert(store.graph.revision(),host);store.spatial.install(host);
        var prepared=BridgeFoundations.plan(level,store,plan.change());
        int piers=0;
        for(var road:prepared.after())if(road.edge().alignment().equals(edge.alignment())){
            h.assertTrue(road.edge().supports().resolved(),"host supports did not finish replanning");
            for(var pier:road.edge().supports().piers()){
                piers++;
                for(var part:pier.parts())for(var face:part.collision())for(var deck:rampDecks)
                    h.assertTrue(RoadEnvelope.check(face.asPier(),deck)==null,"replanned host column or beam still enters ramp clearance");
            }
        }
        h.assertTrue(piers>0,"collision was hidden by removing every host support");
        // An unrelated column remains a genuine obstruction; the envelope was not relaxed.
        h.assertTrue(oldPier.parts().stream().flatMap(p->p.collision().stream()).anyMatch(f->rampDecks.stream().anyMatch(d->RoadEnvelope.check(f.asPier(),d)!=null)),"real column-road overlap was globally disabled");
        System.out.println("FREEFORM5_HOST_BEARINGS oldColumnConflict=true replannedSupports="+piers+" unrelatedColumnStillBlocked=true");
        h.succeed();
    }
    private FreeformStructureWorldTests(){}
}
