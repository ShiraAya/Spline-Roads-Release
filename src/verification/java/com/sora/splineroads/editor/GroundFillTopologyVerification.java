package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.nbt.CompoundTag;

/** Compare the final-only fill view to the original before/after surface path. */
public final class GroundFillTopologyVerification {
    private static int checks;
    private static void check(boolean value,String why){checks++;if(!value)throw new AssertionError(why);}
    private static GraphStorage store(List<RoadGraph.Segment> roads){
        var tag=new CompoundTag();tag.putInt("Schema",1);var store=GraphStorage.read(tag);
        if(!roads.isEmpty())store.graph.replace(store.graph.revision(),List.of(),roads,new UUID(0,610),true);
        store.spatial.installAll(roads);store.spatial.refreshGuides();return store;
    }
    private static void same(GraphStorage store,List<SpatialRoads.Geometry> removed,List<SpatialRoads.Geometry> added,String label){
        var liveIds=Set.copyOf(store.spatial.mapRoadIds());
        var live=new HashMap<UUID,List<RoadEnvelope.Deck>>();for(var id:liveIds)live.put(id,List.copyOf(store.spatial.solid(id)));
        try(var expected=BakedRoadDecks.surfaces(store,removed,added).next();var actual=BakedRoadDecks.finalSurfaces(store,removed,added)){
            check(expected.mapRoadIds().equals(actual.mapRoadIds()),label+": final membership differs");
            check(new HashSet<>(expected.hubs()).equals(new HashSet<>(actual.hubs())),label+": final junctions differ");
            for(var id:expected.mapRoadIds()){
                check(expected.get(id).segment().equals(actual.get(id).segment()),label+": authoritative segment differs");
                check(expected.ribbon(id).equals(actual.ribbon(id)),label+": joined frame differs");
                check(expected.solid(id).equals(actual.solid(id)),label+": physical triangles differ");
                check(expected.laneMasks(id).equals(actual.laneMasks(id)),label+": lane masks differ");
            }
            var expectedFaces=new ArrayList<RoadEnvelope.Deck>();var actualFaces=new ArrayList<RoadEnvelope.Deck>();
            for(var id:expected.mapRoadIds()){expectedFaces.addAll(expected.solid(id));actualFaces.addAll(actual.solid(id));}
            expected.hubs().forEach(h->expectedFaces.addAll(h.deck()));actual.hubs().forEach(h->actualFaces.addAll(h.deck()));
            var oldFill=new GroundFillSupport(expectedFaces);var newFill=new GroundFillSupport(actualFaces);
            var cells=new HashSet<Footprint.Cell>();for(var g:added)cells.addAll(g.cells());
            for(var cell:cells)check(Double.compare(oldFill.limit(cell,96),newFill.limit(cell,96))==0,label+": fill height differs at "+cell);
        }
        check(store.spatial.mapRoadIds().equals(liveIds),label+": source membership mutated");
        for(var id:liveIds)check(store.spatial.solid(id).equals(live.get(id)),label+": source physical surface mutated");
    }
    private static void interchange(double angle,boolean mirror){
        var plan=InterchangeLayout.place(InterchangeLayout.Style.SPUI,new UUID(0,610),new Point3(1245,64,-1307),angle,mirror,5,false,
                InterchangeLayout.MainRoadOptions.defaults(InterchangeLayout.Style.SPUI));
        var roads=plan.roads();var all=roads.stream().map(SpatialRoads.Geometry::of).toList();
        same(store(List.of()),List.of(),all,"empty complete SPUI");
        int half=roads.size()/2;
        var partial=store(roads.subList(0,half));
        same(partial,List.of(),all,"partly installed complete SPUI");
        var full=store(roads);
        same(full,List.of(full.spatial.get(roads.get(half).edge().id())),List.of(),"remove middle work section");
        var first=roads.get(0);var moved=first.reshaped(first.start().moved(first.start().position().add(new Point3(0,.25,0))),
                first.end().moved(first.end().position().add(new Point3(0,.25,0))),first.edge().out().add(new Point3(0,.25,0)),first.edge().in().add(new Point3(0,.25,0)));
        same(full,List.of(full.spatial.get(first.edge().id())),List.of(SpatialRoads.Geometry.of(moved)),"replace authoritative work surface");
    }
    public static void main(String[] args){
        checks=Fix16GroundFillSupportVerification.run();
        interchange(0,false);interchange(.37,true);
        System.out.println("Ground fill final topology verification passed: "+checks+" checks; physical faces, junctions, masks and exact column limits unchanged");
    }
    private GroundFillTopologyVerification(){}
}
