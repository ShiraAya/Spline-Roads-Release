package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;

final class WorldBoundary {
    record Mesh(long stamp,List<BoundaryMesh.Face> faces,List<RoadEnvelope.Deck> collision,Map<Footprint.Cell,List<RoadEnvelope.Deck>> cells,
                Map<Footprint.Cell,Heights> surveyed,Set<Long> surveyedChunks){}
    record Heights(int bottom,int top){
        Heights union(Heights other){return new Heights(Math.min(bottom,other.bottom),Math.max(top,other.top));}
    }
    static Mesh compute(Level level,SpatialRoads.Geometry g,List<RoadEnvelope.Deck> neighbors,long stamp){
        return compute(level,g.ribbon(),g.segment().edge().profile(),g.segment().edge().structure(),g.segment().edge().leftBoundary(),g.segment().edge().rightBoundary(),neighbors,stamp,g.segment().edge().excavation(),g.fixtures(),List.of(),g.segment().edge().interchange());
    }
    static Mesh compute(Level level,RoadRibbon ribbon,CrossSection profile,RoadGraph.Structure structure,BoundaryMesh.Policy left,BoundaryMesh.Policy right,List<RoadEnvelope.Deck> neighbors,long stamp,RoadCut.Layout lining){
        return compute(level,ribbon,profile,structure,left,right,neighbors,stamp,lining,List.of(),List.of(),null);
    }
    static Mesh compute(Level level,RoadRibbon ribbon,CrossSection profile,RoadGraph.Structure structure,BoundaryMesh.Policy left,BoundaryMesh.Policy right,List<RoadEnvelope.Deck> neighbors,long stamp,RoadCut.Layout lining,List<RoadFixtures.Part> fixtures,List<TunnelRoofContact.Shell> roofNeighbors,InterchangeLayout.Piece piece){
        return compute(level,ribbon,profile,structure,left,right,neighbors,stamp,lining,fixtures,roofNeighbors,piece,false,false);
    }
    static Mesh compute(Level level,RoadRibbon ribbon,CrossSection profile,RoadGraph.Structure structure,BoundaryMesh.Policy left,BoundaryMesh.Policy right,List<RoadEnvelope.Deck> neighbors,long stamp,RoadCut.Layout lining,List<RoadFixtures.Part> fixtures,List<TunnelRoofContact.Shell> roofNeighbors,InterchangeLayout.Piece piece,boolean openStart,boolean openEnd){
        var terrain=new HashMap<Column,Optional<BoundaryMesh.Ground>>();
        var outsideLeft=profile.bands().get(0);var outsideRight=profile.bands().get(profile.bands().size()-1);
        // On a direct rising ramp a neighbouring host or planting slot
        // can remove the entire automatic fill skin. A free-standing cap
        // must not survive that cut. Unrelated retaining walls still use
        // their normal terrain and excavation survey.
        boolean direct=piece!=null&&piece.style().supportsSlowRoads(true)
                &&profile.roadClass()==CrossSection.RoadClass.RAMP
                &&ribbon.stations().stream().anyMatch(s->s.widening()!=null&&!s.widening().lateral().isEmpty());
        BoundaryMesh.Terrain survey=(x,z,y,limit)->terrain.computeIfAbsent(new Column(x,z,(int)Math.ceil(y-limit),(int)Math.floor(y+limit),Math.round(y*256)),
                k->Optional.ofNullable(ground(level,k,y))).orElse(null);
        var faces=new ArrayList<>(BoundaryMesh.generate(ribbon,profile.width(),structure,left,right,
                survey,neighbors,outsideLeft.height(),outsideRight.height(),
                    lining,outsideLeft.kind()==CrossSection.Kind.WALK,outsideRight.kind()==CrossSection.Kind.WALK,direct||piece!=null&&piece.diamondRamp()));
        if(openStart||openEnd)for(boolean start:new boolean[]{true,false}){
            if(!(start?openStart:openEnd))continue;
            double at=start?0:ribbon.length();
            if(left.at(at).mode()==BoundaryMesh.Mode.AUTO&&right.at(at).mode()==BoundaryMesh.Mode.AUTO)
                faces.addAll(BoundaryMesh.exposedEnd(ribbon,profile.width(),start,lining,survey,neighbors));
        }
        var covers=new HashMap<CoverColumn,Optional<TunnelRoofContact.Cover>>();
        if(lining.spans().stream().anyMatch(RoadCut.Span::roof)||structure.tunnel())
            faces.addAll(TunnelRoofContact.generate(new TunnelRoofContact.Shell(fixtures,profile.width()),
                    (x,z,low,high)->covers.computeIfAbsent(new CoverColumn(x,z,(int)Math.ceil(high-1e-7)),
                            k->Optional.ofNullable(cover(level,k))).orElse(null),roofNeighbors));
        var collision=new ArrayList<RoadEnvelope.Deck>(faces.size());var cells=new HashMap<Footprint.Cell,List<RoadEnvelope.Deck>>();
        for(var f:faces){
            var deck=new RoadEnvelope.Deck(f.a(),f.b(),f.c(),0,0,0);collision.add(deck);
            cells.computeIfAbsent(new Footprint.Cell(f.cellX(),f.cellZ()),k->new ArrayList<>()).add(deck);
        }
        var surveyed=new HashMap<Footprint.Cell,Heights>();var chunks=new HashSet<Long>();
        for(var column:terrain.keySet()){
            surveyed.merge(new Footprint.Cell(column.x(),column.z()),new Heights(column.min()-1,column.max()),Heights::union);
            chunks.add(net.minecraft.world.level.ChunkPos.asLong(column.x()>>4,column.z()>>4));
        }
        for(var column:covers.keySet()){
            surveyed.merge(new Footprint.Cell(column.x(),column.z()),new Heights(column.y(),column.y()),Heights::union);
            chunks.add(net.minecraft.world.level.ChunkPos.asLong(column.x()>>4,column.z()>>4));
        }
        return new Mesh(stamp,List.copyOf(faces),List.copyOf(collision),cells,surveyed,Set.copyOf(chunks));
    }
    private record CoverColumn(int x,int z,int y){}
    private static TunnelRoofContact.Cover cover(Level level,CoverColumn column){
        var at=new BlockPos(column.x(),column.y(),column.z());
        if(column.y()<level.getMinBuildHeight()||column.y()>=level.getMaxBuildHeight()
                ||!level.getWorldBorder().isWithinBounds(at)||!level.hasChunkAt(at))return null;
        var state=level.getBlockState(at);
        // Only fill the fractional part of the voxel displaced by the actual roof. Searching
        // higher would grow soil through a genuine cave, an exposed roof or unsupported leaves.
        if(com.sora.splineroads.RoadCollisionBlocks.isDeck(state)||state.is(net.minecraft.tags.BlockTags.LEAVES)||!state.getFluidState().isEmpty()
                ||!Block.isShapeFullBlock(state.getCollisionShape(level,at)))return null;
        return new TunnelRoofContact.Cover(column.y(),BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString());
    }
    private record Column(int x,int z,int min,int max,long heightKey){}
    private static BoundaryMesh.Ground ground(Level level,Column column,double near){
        var pos=new BlockPos.MutableBlockPos(column.x,column.min,column.z);
        if(!level.getWorldBorder().isWithinBounds(pos)||!level.hasChunkAt(pos))return null;
        int min=Math.max(level.getMinBuildHeight()+1,column.min);
        int max=Math.min(level.getMaxBuildHeight(),column.max);
        int upper=Math.max(min,Math.min(max+1,(int)Math.ceil(near)));
        int lower=upper-1;
        var above=new BlockPos.MutableBlockPos(column.x,0,column.z);
        // Examine the nearest top first. A tie goes to the higher surface, as on a top-down survey.
        while(lower>=min||upper<=max){
            int top=upper<=max&&(lower<min||upper-near<=near-lower)?upper++:lower--;
            pos.setY(top-1);
            var state=level.getBlockState(pos);
            if(com.sora.splineroads.RoadCollisionBlocks.isDeck(state)||!state.getFluidState().isEmpty()||!Block.isShapeFullBlock(state.getCollisionShape(level,pos)))continue;
            above.setY(top);var cover=level.getBlockState(above);
            if(!cover.getFluidState().isEmpty()||(!com.sora.splineroads.RoadCollisionBlocks.isDeck(cover)&&!cover.getCollisionShape(level,above).isEmpty()))continue;
            return new BoundaryMesh.Ground(top,BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString());
        }
        // A tall intact bank may have no exposed top inside this short survey.
        // Distinguish an entirely solid column from empty space so a neighbouring
        // ramp skirt cannot pass through it while joining two lower edge samples.
        String buriedMaterial=null;
        for(int y=min-1;y<max;y++){
            pos.setY(y);var state=level.getBlockState(pos);
            if(com.sora.splineroads.RoadCollisionBlocks.isDeck(state)||!state.getFluidState().isEmpty()
                    ||!Block.isShapeFullBlock(state.getCollisionShape(level,pos)))return null;
            buriedMaterial=BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
        }
        if(buriedMaterial!=null)return new BoundaryMesh.Ground(max+1,buriedMaterial);
        return null;
    }
    private WorldBoundary(){}
}
