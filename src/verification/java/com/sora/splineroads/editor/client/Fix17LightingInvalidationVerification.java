package com.sora.splineroads.editor.client;

import java.lang.reflect.Field;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.core.BlockPos;

/** Exact sample counts, packet coalescing and subscription lifetime; not an FPS benchmark. */
public final class Fix17LightingInvalidationVerification {
    private static int checks;
    private static void require(boolean value,String why){checks++;if(!value)throw new AssertionError(why);}
    private static int tracked(String field){
        try{Field f=PavementLighting.class.getDeclaredField(field);f.setAccessible(true);return ((Map<?,?>)f.get(null)).size();}
        catch(ReflectiveOperationException e){throw new AssertionError(e);}
    }
    private static void regionalPackets(){
        int beforeChunks=tracked("worldChunks"),beforeUsers=tracked("worldUsers");
        int chunks=64,perChunk=128,original=LightTexture.pack(4,15);
        var samples=new PavementLighting.Samples();var current=new HashMap<Long,Integer>();
        var positions=new ArrayList<List<Long>>();
        for(int c=0;c<chunks;c++){
            var local=new ArrayList<Long>();int cx=c%8-4,cz=c/8-4;
            for(int i=0;i<perChunk;i++){
                long key=BlockPos.asLong(cx*16+(i&15),64+(i>>4),cz*16+7);
                samples.record(key,original);samples.record(key,original);current.put(key,original);local.add(key);
            }
            positions.add(local);
        }
        require(samples.size()==chunks*perChunk,"Shared vertices must remain deduplicated across capture calls");
        var reads=new AtomicInteger();
        require(samples.refreshChangedChunks(k->{reads.incrementAndGet();return current.get(k);}).isEmpty()&&reads.get()==0,
                "Stable frames must make no world light queries");
        int changedChunk=21,cx=changedChunk%8-4,cz=changedChunk/8-4;
        for(int packet=0;packet<32;packet++)PavementLighting.worldChunkChanged(cx,cz);
        require(samples.dirty(),"Relevant chunk packets must reach world meshes");
        require(samples.refreshChangedChunks(k->{reads.incrementAndGet();return current.get(k);}).isEmpty(),
                "Packets with unchanged vertex light must preserve the mesh");
        require(reads.get()==perChunk,"Coalesced packets must inspect only their contributing chunk: "+reads.get());
        require(!samples.dirty(),"An unchanged packet must be acknowledged");
        reads.set(0);samples.refreshChangedChunks(k->{reads.incrementAndGet();return current.get(k);});
        require(reads.get()==0,"Acknowledged packets must not rescan stable samples");

        long sky=positions.get(changedChunk).get(17),block=positions.get(changedChunk+1).get(73);
        current.put(sky,LightTexture.pack(4,8));current.put(block,LightTexture.pack(12,15));
        PavementLighting.worldChunkChanged(cx,cz);PavementLighting.worldChunkChanged(cx+1,cz);
        var changed=samples.refreshChangedChunks(k->{reads.incrementAndGet();return current.get(k);});
        require(reads.get()==2*perChunk,"Two dirty chunks must not scan the other 62 chunks");
        require(changed.equals(Map.of(sky,current.get(sky),block,current.get(block))),"Refresh must report exact sky and block light changes");
        require(samples.value(sky)==current.get(sky)&&samples.value(block)==current.get(block),"Refresh must update its saved raw light values");
        require(!samples.dirty(),"All refreshed chunks must be acknowledged");
        reads.set(0);require(samples.unchanged(k->{reads.incrementAndGet();return current.get(k);}),"Cached values must agree with a complete independent verification");
        require(reads.get()==chunks*perChunk,"The full-scan comparator must read every actual sample");
        System.out.println("Fix17 light invalidation: 64 chunks / 8192 unique samples; one unchanged chunk packet: full scan 8192 -> 128 light reads; stable frame: 0; two changed chunks: 256 reads / 2 changed samples");
        samples.close();
        require(tracked("worldChunks")==beforeChunks&&tracked("worldUsers")==beforeUsers,"Closing a regional mesh must release every chunk subscription");
    }
    private static void lifetimeAndCapture(){
        int beforeChunks=tracked("worldChunks"),beforeUsers=tracked("worldUsers");
        long a=BlockPos.asLong(-17,64,15),b=BlockPos.asLong(-18,64,15);int initial=LightTexture.pack(0,15),next=LightTexture.pack(3,14);
        var first=new PavementLighting.Samples();var second=new PavementLighting.Samples();var preview=new PavementLighting.Samples(true);
        first.record(a,initial);first.record(b,initial);second.record(a,initial);preview.record(a,initial);
        PavementLighting.previewChunkChanged(-2,0);
        require(preview.dirty()&&!first.dirty()&&!second.dirty(),"Preview invalidation must remain independent from world sampling");
        preview.close();PavementLighting.worldChunkChanged(-2,0);
        first.record(a,next); // A later capture must not acknowledge still-stale neighbours in the same chunk.
        require(first.dirty()&&second.dirty(),"Recording extra geometry must not swallow a pending packet");
        require(!first.unchangedChangedChunks(k->next),"The unchanged predicate must detect remaining stale points");
        require(first.dirty(),"A changed value must remain pending until refresh or rebuild");
        var changed=first.refreshChangedChunks(k->next);
        require(changed.equals(Map.of(b,next)),"Only stale neighbours need VBO light changes after a partial capture");
        first.close();PavementLighting.worldChunkChanged(-2,0);
        require(second.dirty(),"Closing one mesh must preserve another mesh's subscription");
        require(second.refreshChangedChunks(k->next).equals(Map.of(a,next)),"A surviving mesh must receive the later value");
        second.close();second.close();
        require(tracked("worldChunks")==beforeChunks&&tracked("worldUsers")==beforeUsers,"Repeated close must not leak or underflow registrations");
        var replacement=new PavementLighting.Samples();replacement.record(a,next);
        require(!replacement.dirty(),"Rebuilt meshes must start with the current observation");replacement.close();
    }
    private static void boundedRefresh(){
        var samples=new PavementLighting.Samples();var expected=new HashMap<Long,Integer>();
        for(int i=0;i<1024;i++){
            long pos=BlockPos.asLong(i&15,70+(i>>4),3);samples.record(pos,LightTexture.pack(0,15));expected.put(pos,LightTexture.pack(9,12));
        }
        PavementLighting.worldChunkChanged(0,0);var collected=new HashMap<Long,Integer>();var reads=new AtomicInteger();
        var first=samples.refreshBounded(k->{reads.incrementAndGet();return expected.get(k);},Long.MAX_VALUE,73,()->0);
        collected.putAll(first.changed());
        require(reads.get()==73&&!first.complete()&&samples.dirty(),"Light refresh must yield inside a dirty chunk after its exact read budget");
        // A fresh light packet while a scan is suspended must not be swallowed.
        for(var key:expected.keySet())expected.put(key,LightTexture.pack(11,10));
        PavementLighting.worldChunkChanged(0,0);boolean complete=false;int passes=0;
        while(!complete&&passes++<40){
            reads.set(0);var next=samples.refreshBounded(k->{reads.incrementAndGet();return expected.get(k);},Long.MAX_VALUE,73,()->0);
            require(reads.get()<=73,"Every resumed refresh respects the per-step light budget");collected.putAll(next.changed());complete=next.complete();
        }
        require(complete&&!samples.dirty(),"Partial light refresh must eventually acknowledge the newest packet");
        require(collected.equals(expected),"No light value may be lost across a mid-scan packet");
        for(var e:expected.entrySet())require(samples.value(e.getKey())==e.getValue(),"The completed sample cache must contain the latest exact packed light");
        samples.close();
    }
    private static void fairRefresh(){
        var samples=new PavementLighting.Samples();int initial=LightTexture.pack(0,15),next=LightTexture.pack(8,11),perChunk=512;
        var points=new ArrayList<List<Long>>();
        for(int chunk=0;chunk<2;chunk++){
            var local=new ArrayList<Long>();
            for(int i=0;i<perChunk;i++){long p=BlockPos.asLong(chunk*16+(i&15),70+(i>>8),(i>>4)&15);samples.record(p,initial);local.add(p);}
            points.add(local);PavementLighting.worldChunkChanged(chunk,0);
        }
        var visited=new HashSet<Long>();
        var first=samples.refreshBounded(p->{visited.add(p);return next;},0,256,()->100);
        require(visited.size()==1&&!first.complete(),"An already expired light budget must make exactly one sample of progress");
        long firstPoint=visited.iterator().next();int hot=BlockPos.getX(firstPoint)>>4,cold=1-hot;visited.clear();
        // Keep invalidating the first hash-table chunk throughout its partial
        // scan. The second chunk still has to finish within the same round.
        for(int frame=0;frame<70&&!visited.containsAll(points.get(cold));frame++){
            PavementLighting.worldChunkChanged(hot,0);
            samples.refreshBounded(p->{visited.add(p);return next;},Long.MAX_VALUE,17,()->0);
        }
        require(visited.containsAll(points.get(cold)),"A continuously changing first chunk starved a stable dirty neighbour");
        for(long p:points.get(cold))require(samples.value(p)==next,"The neighbour's exact latest light was not installed");
        boolean complete=false;
        for(int pass=0;pass<10&&!complete;pass++)complete=samples.refreshBounded(p->next,Long.MAX_VALUE,256,()->0).complete();
        require(complete&&!samples.dirty(),"The fair queue did not drain after packets stopped");samples.close();
    }
    private static void captureDuringPartialRefresh(){
        var samples=new PavementLighting.Samples();int original=LightTexture.pack(0,15),next=LightTexture.pack(7,9);
        var points=new ArrayList<Long>();
        for(int i=0;i<512;i++){long p=BlockPos.asLong(i&15,70+(i>>8),(i>>4)&15);samples.record(p,original);points.add(p);}
        PavementLighting.worldChunkChanged(0,0);
        var first=samples.refreshBounded(p->next,Long.MAX_VALUE,7,()->0);
        require(!first.complete(),"Capture-growth test must suspend the original sample iterator");
        // A newly visible paint mesh records additional vertices in the same
        // Samples object on the fallback renderer, forcing several rehashes.
        for(int i=512;i<8192;i++)samples.record(BlockPos.asLong(i&15,70+(i>>8),(i>>4)&15),next);
        boolean complete=false;
        for(int pass=0;pass<40&&!complete;pass++)complete=samples.refreshBounded(p->next,Long.MAX_VALUE,256,()->0).complete();
        require(complete&&!samples.dirty(),"Sample growth lost or permanently suspended the pending lighting pass");
        for(long p:points)require(samples.value(p)==next,"A table rehash skipped an old light sample while acknowledging its chunk");
        samples.close();
    }
    public static int run(){checks=0;regionalPackets();lifetimeAndCapture();boundedRefresh();fairRefresh();captureDuringPartialRefresh();System.out.println("Fix17 lighting invalidation: "+checks+" checks passed");return checks;}
    public static void main(String[] args){run();}
    private Fix17LightingInvalidationVerification(){}
}
