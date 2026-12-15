package com.sora.splineroads.graph;

import java.util.*;

/** Restore lower-road pier seats on the real clipped pavement of an access.
 * A saved native face does not retain its original band identity. Only the
 * coplanar overlap with the current, mapped refuge is a permitted seat;
 * the rest of the same face remains protected roadway. */
public final class NativeSupportSeats {
    public static List<RoadEnvelope.Deck> apply(List<RoadEnvelope.Deck> actual,RoadRibbon path,
                                               CrossSection profile,double clearance){
        var seats=RoadEnvelope.decks(path,profile,clearance).stream().filter(RoadEnvelope.Deck::plantingSeat).toList();
        if(seats.isEmpty()||actual.isEmpty())return actual;
        var index=new DeckClipIndex(seats);var result=new ArrayList<RoadEnvelope.Deck>(actual.size());
        var candidates=new ArrayList<RoadEnvelope.Deck>();
        for(var face:actual){
            if(face.plantingSeat()){result.add(face);continue;}
            candidates.clear();index.collect(face.a(),face.b(),face.c(),face.c(),candidates);
            List<RoadEnvelope.Deck> remaining=List.of(face);
            for(var seat:candidates){
                if(!RoadEnvelope.coplanarOverlap(face,seat))continue;
                var next=new ArrayList<RoadEnvelope.Deck>();
                for(var piece:remaining){
                    if(!RoadEnvelope.coplanarOverlap(piece,seat)){next.add(piece);continue;}
                    var overlap=RoadEnvelope.overlap(piece,seat);
                    for(int i=2;i<overlap.size();i++){
                        var marked=new RoadEnvelope.Deck(overlap.get(0),overlap.get(i-1),overlap.get(i),
                                piece.clearance(),piece.strip(),piece.thickness(),true,piece.pier(),piece.contact());
                        if(Math.abs(marked.area())>1e-10)result.add(marked);
                    }
                    next.addAll(RoadEnvelope.subtract(piece,seat));
                }
                remaining=next;if(remaining.isEmpty())break;
            }
            result.addAll(remaining);
        }
        return List.copyOf(result);
    }
    private NativeSupportSeats(){}
}
