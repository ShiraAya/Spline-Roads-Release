package com.sora.splineroads.graph;

import com.sora.splineroads.legacy22.WeakIdentityCache;
import java.util.*;

/** Conservative broad phase for repeated block-column collision queries.
 * Exact triangle clipping and collision resolution remain with the caller. */
public final class DeckColumnIndex {
    private static final long MAX_CHUNKS_PER_FACE=256;
    public static final int MAX_REFERENCES=32_768;
    private record Bounds(RoadEnvelope.Deck face,int order,double minX,double minZ,double maxX,double maxZ){
        boolean overlaps(int x,int z){return x<maxX&&x+1.0>minX&&z<maxZ&&z+1.0>minZ;}
    }
    private final Map<Long,List<Bounds>> chunks=new HashMap<>();
    private final List<Bounds> wide=new ArrayList<>();
    private int references;

    public DeckColumnIndex(List<RoadEnvelope.Deck> faces){this(faces,MAX_REFERENCES);}
    private DeckColumnIndex(List<RoadEnvelope.Deck> faces,int budget){
        if(faces.size()>budget)throw new IllegalArgumentException("Deck index exceeds its reference budget");
        // Reserve one reference per face first. Chunk duplication may use only what
        // remains, so a collection of individually modest faces is bounded as well.
        long extra=budget-faces.size();
        int order=0;
        for(var face:faces){
            var a=face.a();var b=face.b();var c=face.c();
            var bounds=new Bounds(face,order++,Math.min(a.x(),Math.min(b.x(),c.x())),
                    Math.min(a.z(),Math.min(b.z(),c.z())),Math.max(a.x(),Math.max(b.x(),c.x())),
                    Math.max(a.z(),Math.max(b.z(),c.z())));
            int left=(int)Math.floor(bounds.minX())>>4,right=((int)Math.ceil(bounds.maxX())-1)>>4;
            int top=(int)Math.floor(bounds.minZ())>>4,bottom=((int)Math.ceil(bounds.maxZ())-1)>>4;
            long count=(1L+right-left)*(1L+bottom-top);
            // Very broad faces must not allocate an unbounded grid. The fallback still
            // uses the same bounds and preserves their position in the source sequence.
            if(count>MAX_CHUNKS_PER_FACE||count-1>extra){wide.add(bounds);references++;continue;}
            extra-=Math.max(0,count-1);
            for(int x=left;x<=right;x++)for(int z=top;z<=bottom;z++){
                chunks.computeIfAbsent(key(x,z),k->new ArrayList<>()).add(bounds);references++;
            }
        }
    }
    private static long key(int x,int z){return (x&0xffffffffL)|((long)z<<32);}
    public int references(){return references;}

    /** Add possible contacts in source order, including negative-coordinate chunk edges. */
    public void collect(int x,int z,Collection<RoadEnvelope.Deck> target){
        var local=chunks.getOrDefault(key(x>>4,z>>4),List.of());
        int at=0,broad=0;
        while(at<local.size()||broad<wide.size()){
            Bounds next;
            if(broad==wide.size()||at<local.size()&&local.get(at).order()<wide.get(broad).order())next=local.get(at++);
            else next=wide.get(broad++);
            if(next.overlaps(x,z))target.add(next.face());
        }
    }

    /** Geometry lists are immutable and replaced on edits. Weak identity keys avoid
     * hashing every triangle and do not retain retired road or world snapshots. */
    public static final class Cache {
        private final WeakIdentityCache<List<RoadEnvelope.Deck>,DeckColumnIndex> values;
        private final int indexBudget;
        private final java.util.function.Function<List<RoadEnvelope.Deck>,DeckColumnIndex> build;
        public Cache(){this(1024,500_000);}
        public Cache(int maxEntries,long maxReferences){
            values=new WeakIdentityCache<>(maxEntries,maxReferences,DeckColumnIndex::references);
            indexBudget=(int)Math.min(MAX_REFERENCES,maxReferences);
            build=faces->new DeckColumnIndex(faces,indexBudget);
        }
        public void collect(List<RoadEnvelope.Deck> source,int x,int z,Collection<RoadEnvelope.Deck> target){
            if(source.isEmpty())return;
            // A straight road can consist of just two triangles. Keep its original
            // cheap scan instead of allocating an index which cannot pay for itself.
            // Oversized source lists also stay on the direct path: repeatedly
            // constructing an index that the cache must reject would regress them.
            if(source.size()<16||source.size()>indexBudget){target.addAll(source);return;}
            values.get(source,build).collect(x,z,target);
        }
        public WeakIdentityCache.Stats stats(){return values.stats();}
    }
}
