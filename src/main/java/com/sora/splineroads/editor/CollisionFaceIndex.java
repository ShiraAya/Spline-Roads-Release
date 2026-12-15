package com.sora.splineroads.editor;

import com.sora.splineroads.graph.DeckColumnIndex;
import com.sora.splineroads.graph.Footprint;
import com.sora.splineroads.graph.RoadEnvelope;
import java.util.ArrayList;
import java.util.List;

/** Immutable roadside contacts, grouped by chunk without materializing every covered block. */
final class CollisionFaceIndex {
    static final CollisionFaceIndex EMPTY=new CollisionFaceIndex(List.of());
    private final List<RoadEnvelope.Deck> faces;
    private final DeckColumnIndex chunks;

    CollisionFaceIndex(List<RoadEnvelope.Deck> faces) {
        this.faces=List.copyOf(faces);
        for(var face:faces)Footprint.validateBudget(new Footprint.Triangle(face.a(),face.b(),face.c()),16384);
        // The existing bounded index preserves source order and duplicate faces.
        // Small lists and exceptional oversized lists keep a bounded-storage scan.
        chunks=faces.size()<16||faces.size()>DeckColumnIndex.MAX_REFERENCES?null:new DeckColumnIndex(this.faces);
    }

    List<RoadEnvelope.Deck> at(Footprint.Cell cell) {
        if(faces.isEmpty())return List.of();
        List<RoadEnvelope.Deck> candidates=faces;
        if(chunks!=null){var local=new ArrayList<RoadEnvelope.Deck>();chunks.collect(cell.x(),cell.z(),local);candidates=local;}
        var result=new ArrayList<RoadEnvelope.Deck>();
        for(var face:candidates)
            if(Footprint.coversCell(new Footprint.Triangle(face.a(),face.b(),face.c()),cell.x(),cell.z()))result.add(face);
        return List.copyOf(result);
    }
}
