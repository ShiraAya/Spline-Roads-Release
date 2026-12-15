package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.gametest.*;

/** Actual loaded terrain snapshots exercise the client observation revision path. */
@GameTestHolder("splineroads") @PrefixGameTestTemplate(false)
public final class Fix17InvalidationWorldTests {
    @GameTest(template="flat_plot",batch="fix17_invalidation",timeoutTicks=200)
    public static void chunkObservationRetainsGeometryUntilTerrainChanges(GameTestHelper h){
        verify(h.getLevel(),h.absolutePos(new BlockPos(4,18,6)),(ok,why)->h.assertTrue(ok,why));h.succeed();
    }
    /** Also callable by the graphical fixture after the timed movement passes. */
    public static void verify(net.minecraft.server.level.ServerLevel level,BlockPos base,java.util.function.BiConsumer<Boolean,String> require){
        for(int x=-2;x<=16;x++)for(int z=-8;z<=8;z++)for(int y=-4;y<=4;y++)
            level.setBlock(base.offset(x,y,z),Blocks.AIR.defaultBlockState(),2);
        for(int x=0;x<=14;x++)level.setBlock(base.offset(x,-2,6),Blocks.STONE.defaultBlockState(),2);
        var a=new RoadGraph.Node(UUID.randomUUID(),new Point3(base.getX(),base.getY(),base.getZ()));
        var b=new RoadGraph.Node(UUID.randomUUID(),new Point3(base.getX()+14,base.getY(),base.getZ()));var curve=RoadCurve.line(a.position(),b.position());
        var protect=new BoundaryMesh.Policy(BoundaryMesh.Mode.PROTECT,2,2,"");
        var edge=new RoadGraph.Edge(UUID.randomUUID(),UUID.randomUUID(),a.id(),b.id(),curve.out(),curve.in(),CrossSection.TWO_LANE,5,
                RoadGraph.Structure.AUTO,RoadGraph.RailPath.NONE,protect,BoundaryMesh.Policy.AUTO);
        var road=new RoadGraph.Segment(a,b,edge);int events=0,invalidations=0;
        try(var index=new SpatialRoads()){
            index.install(road);var geometry=index.get(edge.id());
            for(long key:geometry.chunks())level.getChunk(ChunkPos.getX(key),ChunkPos.getZ(key));
            var initial=index.boundary(level,geometry);long revision=index.renderGeometryStamp(level,edge.id());
            require.accept(!initial.faces().isEmpty(),"Fixture must render an actual stone terrain connection");
            require.accept(initial.faces().stream().allMatch(f->f.material().equals("minecraft:stone")),"Initial terrain material is incorrect");
            for(int repeat=0;repeat<4;repeat++)for(long key:geometry.chunks()){
                index.clientChunkChanged(key);events++;
                if(index.renderGeometryStamp(level,edge.id())!=revision)invalidations++;
            }
            var stable=index.boundary(level,geometry);
            require.accept(invalidations==0,"Unchanged chunk observations rebuilt terrain geometry "+invalidations+" times");
            require.accept(stable.faces()==initial.faces()&&stable.collision()==initial.collision()&&stable.cells()==initial.cells(),
                    "Unchanged terrain must retain the exact face, collision and raster objects");

            // A chunk packet can reveal terrain that was unavailable to the old
            // observation. Change only the snapshot and emit availability events,
            // with no authored-road/block revision on this independent index.
            for(int x=0;x<=14;x++)level.setBlock(base.offset(x,-2,6),Blocks.OAK_PLANKS.defaultBlockState(),2);
            for(long key:geometry.chunks())index.clientChunkChanged(key);
            long discovered=index.renderGeometryStamp(level,edge.id());var wood=index.boundary(level,geometry);
            require.accept(discovered>revision,"Newly observed terrain material must rebuild the render geometry");
            require.accept(wood.faces().stream().anyMatch(f->f.material().equals("minecraft:oak_planks")),"Newly observed terrain is missing from the real mesh");

            // A distant overhead edit can leave this exact side boundary
            // unchanged while requiring a different pavement cover partition.
            var roof=base.offset(7,6,0);level.setBlock(roof,Blocks.STONE.defaultBlockState(),2);
            index.blockChanged(ChunkPos.asLong(roof.getX()>>4,roof.getZ()>>4));
            long covered=index.renderGeometryStamp(level,edge.id());
            require.accept(covered>discovered,"An actual block edit with unchanged road and side-boundary geometry must still rebuild");
            require.accept(index.boundary(level,geometry).faces()==wood.faces(),"Unchanged side-boundary faces should retain their identity after the block edit");
            level.setBlock(roof,Blocks.AIR.defaultBlockState(),2);

            // Genuine edits keep the full invalidation path, including removal
            // of the last terrain contact and its collision faces.
            for(int x=0;x<=14;x++)level.setBlock(base.offset(x,-2,6),Blocks.AIR.defaultBlockState(),2);
            for(long key:geometry.chunks())index.blockChanged(key);
            long edited=index.renderGeometryStamp(level,edge.id());var removed=index.boundary(level,geometry);
            require.accept(edited>covered,"A real block edit must invalidate the previous mesh");
            require.accept(removed.faces().isEmpty()&&removed.collision().isEmpty()&&removed.cells().isEmpty(),"Removed terrain left stale visible or collision geometry");
            System.out.println("FIX17_INVALIDATION_WORLD lifecycle_events="+events+" unchanged_geometry_invalidations="+invalidations+
                    " initial_faces="+initial.faces().size()+" discovered_faces="+wood.faces().size()+" removed_faces="+removed.faces().size());
        }
    }
    private Fix17InvalidationWorldTests(){}
}
