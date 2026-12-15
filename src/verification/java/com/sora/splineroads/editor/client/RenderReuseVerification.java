package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.StreetDecor;
import com.sora.splineroads.graph.Point3;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;

/** CPU planning/sample regressions. These counts do not measure GPU work or game FPS. */
public final class RenderReuseVerification {
    private static int checks;
    private static void require(boolean ok,String why){if(!ok)throw new AssertionError(why);checks++;}

    private static int submissions(List<CityEditor.Region> regions,Predicate<UUID> individual){
        int count=0;
        var emitted=new HashSet<UUID>();boolean unique=true,protectedChanges=true;
        for(var region:regions){
            boolean batch=region.canBatch(individual);
            if(batch)count++;
            else count+=region.members.size();
            for(var id:region.members.keySet()){
                unique&=emitted.add(id);
                protectedChanges&=!batch||individual==null||!individual.test(id);
            }
        }
        require(unique,"Every road belongs to exactly one submission group");
        require(protectedChanges,"Edited or hidden roads cannot leak into a static region");
        require(emitted.size()==1024,"The plan must retain every road, including neighbors of a selected road");
        return count;
    }
    private static void batches(){
        var regions=new ArrayList<CityEditor.Region>();
        for(int r=0;r<64;r++){
            var region=new CityEditor.Region();
            // The batching decision only reads road IDs. No VBO or GL context is needed.
            for(int i=0;i<16;i++)region.members.put(new UUID(r,i),null);
            regions.add(region);
        }
        require(submissions(regions,null)==64,"An unedited scene retains one submission per region");
        var changes=new HashSet<UUID>();changes.add(new UUID(5,2));
        require(submissions(regions,changes::contains)==79,"One selected road unbatches one region, not all 64 regions");
        // Connected-road/turn previews may affect more than the selected road's region.
        changes.add(new UUID(6,4));changes.add(new UUID(5,9));
        require(submissions(regions,changes::contains)==94,"Every affected region leaves the shared batch, including preview neighbors");
        require(submissions(regions,id->true)==1024,"Editing every road still takes the individual path");
        changes.clear();
        require(submissions(regions,changes::contains)==64,"Clearing selection immediately restores all static batches");
        System.out.println("Render batching scenario: 1024 roads / 64 regions / 1 edited road: 1024 -> 79 mesh-group submissions (same per-group material assumption; not measured FPS)");
    }

    private static void lights(){
        long volumeQueries=0,vertexQueries=0,shelterVolume=0,shelterVertices=0;
        for(var kind:StreetDecor.Kind.FURNITURE)for(int rotation=0;rotation<24;rotation++){
            var item=StreetDecor.preview(kind,new Point3(10.25,64.1,-9.4),rotation);
            var samples=new PavementLighting.Samples();var points=new HashSet<Long>();
            for(var part:item.parts())if(part.visible()){
                for(var p:part.bottom())points.add(BlockPos.containing(p.x(),p.y(),p.z()).asLong());
                for(var p:part.top())points.add(BlockPos.containing(p.x(),p.y(),p.z()).asLong());
            }
            var values=new HashMap<Long,Integer>();
            for(long p:points){values.put(p,0xf000f0);samples.record(p,0xf000f0);samples.record(p,0xf000f0);}
            require(samples.size()==points.size(),"Repeated face corners must share one light sample");
            var reads=new AtomicInteger();
            require(samples.unchanged(key->{reads.incrementAndGet();return values.getOrDefault(key,0);}),"Unchanged vertex light retains the model");
            require(reads.get()==points.size(),"A stable mesh queries each contributing block once");
            long first=points.iterator().next();values.put(first,0xe000f0);
            require(!samples.unchanged(key->values.getOrDefault(key,0)),"A sky-light change at a drawn vertex must invalidate the mesh");
            values.put(first,0xf000e0);
            require(!samples.unchanged(key->values.getOrDefault(key,0)),"A block-light change at a drawn vertex must invalidate the mesh");
            values.put(first,0xf000f0);
            var box=item.bounds();long volume=0;
            for(var p:BlockPos.betweenClosed(BlockPos.containing(box.minX,box.minY,box.minZ),BlockPos.containing(box.maxX,box.maxY,box.maxZ))){
                volume++;
                if(!points.contains(p.asLong()))values.put(p.asLong(),0);
            }
            require(samples.unchanged(key->values.getOrDefault(key,0)),"Lighting in unrendered interior/air cells must not rebuild the model");
            require(points.size()<=volume,"Exact contributing cells are bounded by the old whole-box scan");
            volumeQueries+=volume;vertexQueries+=points.size();
            if(kind==StreetDecor.Kind.BUS_SHELTER){shelterVolume+=volume;shelterVertices+=points.size();}
        }
        require(vertexQueries<volumeQueries,"The actual decor geometry must require fewer stable-state light queries");
        System.out.println("Decor light samples, "+StreetDecor.Kind.FURNITURE.size()+" models x 24 rotations at (10.25,64.1,-9.4): "+volumeQueries+" -> "+vertexQueries+" queries per full refresh");
        System.out.println("Bus-shelter subset, 24 rotations: "+shelterVolume+" -> "+shelterVertices+" light queries per full refresh");
    }

    private static void cadence(){
        for(long time:new long[]{-3,0,1,19,20,42,100,1_000_000})for(int phase:new int[]{Integer.MIN_VALUE,-21,-1,0,1,19,20,21,Integer.MAX_VALUE}){
            long next=StreetDecorRender.nextCheck(time,phase);
            require(next>time&&next<=time+20,"Visible models keep at most the existing 20-tick light refresh delay");
            require(Math.floorMod(next,20)==Math.floorMod(phase,20),"Object light checks use a stable phase even after being culled");
        }
        var checksPerTick=new int[21];
        for(int i=0;i<1000;i++)checksPerTick[(int)StreetDecorRender.nextCheck(0,new UUID(0,i).hashCode())]++;
        require(Arrays.stream(checksPerTick).sum()==1000,"Staggering does not skip light checks");
        require(Arrays.stream(checksPerTick).max().orElseThrow()==50,"A uniform 1000-object fixture spreads checks over the 20 ticks");
        System.out.println("Light refresh schedule, 1000 uniformly phased objects: peak 1000 -> 50 model checks/tick; same 1000 checks per 20 ticks");
    }

    public static int run(){checks=0;batches();lights();cadence();return checks;}
    public static void main(String[] args){System.out.println("Render reuse: "+run()+" checks passed");}
    private RenderReuseVerification(){}
}
