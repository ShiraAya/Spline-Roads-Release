package com.sora.splineroads.editor.client;

import com.sora.splineroads.graph.*;
import java.util.*;

/** Lightweight rendering view of a fully built, immutable geometry snapshot. */
final class JunctionSurface {
    final List<JunctionFaces.Quad> quads;
    JunctionSurface(JunctionFaces faces){quads=faces.quads();}
    JunctionSurface(RoadRibbon ribbon,CrossSection profile,List<RoadPaint.Strip> paint,Map<Integer,List<RoadEnvelope.Deck>> masks,List<RoadEnvelope.Deck> opening){
        this(ribbon,profile,paint,masks,opening,List.of());
    }
    JunctionSurface(RoadRibbon ribbon,CrossSection profile,List<RoadPaint.Strip> paint,Map<Integer,List<RoadEnvelope.Deck>> masks,List<RoadEnvelope.Deck> opening,List<RoadEnvelope.Deck> paintMasks){
        this(new JunctionFaces(ribbon,profile,paint,masks,opening,paintMasks));
    }
}
