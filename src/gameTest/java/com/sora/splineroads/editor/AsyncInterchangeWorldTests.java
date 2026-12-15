package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraftforge.gametest.*;

@GameTestHolder("sr_surface_feedback")
@PrefixGameTestTemplate(false)
public final class AsyncInterchangeWorldTests {
    @GameTest(template="flat_plot",timeoutTicks=200)
    public static void publishedRailsInvalidateVehicleTiles(GameTestHelper h){
        var level=h.getLevel();var origin=h.absolutePos(BlockPos.ZERO);
        double y=level.getMaxBuildHeight()-40.25;int x=(origin.getX()+30400)&~15,z=(origin.getZ()+23200)&~15;
        var a=new RoadGraph.Node(UUID.randomUUID(),new Point3(x+2.25,y,z+8.25));
        var b=new RoadGraph.Node(UUID.randomUUID(),new Point3(x+45.25,y,z+8.25));
        var curve=RoadCurve.line(a.position(),b.position());var profile=CrossSection.TWO_LANE;
        var off=new BoundaryMesh.Policy(BoundaryMesh.Mode.PROTECT,0,0,"");
        var piece=new InterchangeLayout.Piece(UUID.randomUUID(),InterchangeLayout.Style.STACK,0,"主路 1",
                List.of(new InterchangeLayout.Knot(a.position(),profile.width()),new InterchangeLayout.Knot(b.position(),profile.width())));
        var road=new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),UUID.randomUUID(),a.id(),b.id(),curve.out(),curve.in(),profile,5,
                RoadGraph.Structure.ELEVATED,RoadGraph.RailPath.NONE,off,off).withInterchange(piece));
        var sync=new SpatialRoads();sync.install(road);var contacts=sync.roadsideContacts(road.edge().id());
        h.assertTrue(!contacts.isEmpty(),"test road must have generated guardrail contacts");
        var tasks=new ArrayDeque<Runnable>();var client=new SpatialRoads(tasks::add);client.install(road);client.initializeVehicles();client.epoch();
        for(long chunk:client.get(road.edge().id()).chunks())level.getChunk(net.minecraft.world.level.ChunkPos.getX(chunk),net.minecraft.world.level.ChunkPos.getZ(chunk));
        BlockPos probe=null;
        for(var face:contacts){
            var center=face.a().add(face.b()).add(face.c()).mul(1./3);
            var candidate=BlockPos.containing(center.x(),center.y(),center.z());
            // A rail-only block, above the deck. Its tile is built while the worker is pending.
            if(candidate.getY()<=y+.2)continue;
            if(client.vehicles.probe(level,client,candidate).isEmpty()){probe=candidate;break;}
        }
        h.assertTrue(probe!=null,"test could not find an initially empty guardrail block");
        long before=client.vehicles.builds+client.vehicles.diskHits;
        h.assertTrue(tasks.size()==1,"geometry was not deferred to the worker");tasks.removeFirst().run();client.epoch();
        h.assertTrue(!client.vehicles.probe(level,client,probe).isEmpty(),"published guardrail left a previously warm vehicle tile empty");
        h.assertTrue(client.vehicles.builds+client.vehicles.diskHits>before,"publication did not invalidate vehicle collision tiles");
        long stable=client.vehicles.builds+client.vehicles.diskHits;client.epoch();client.vehicles.probe(level,client,probe);
        h.assertTrue(client.vehicles.builds+client.vehicles.diskHits==stable,"unchanged geometry repeatedly rebuilt vehicle tiles");
        client.remove(road.edge().id());
        h.assertTrue(client.vehicles.probe(level,client,probe).isEmpty(),"unloaded road retained a guardrail collision tile");
        client.close();sync.close();h.succeed();
    }
    private AsyncInterchangeWorldTests(){}
}
