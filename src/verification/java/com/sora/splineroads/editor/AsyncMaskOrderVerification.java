package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.Executor;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;

/** A saved failing interchange uses distinct legal UUIDs with identical hashes.
 * Installation/removal and worker-snapshot insertion must not reorder cuts. */
public final class AsyncMaskOrderVerification {
    private static int checks;
    private static void check(boolean condition,String message){checks++;if(!condition)throw new AssertionError(message);}
    private static final class Worker implements Executor {
        final ArrayDeque<Runnable> tasks=new ArrayDeque<>();
        public void execute(Runnable task){tasks.add(task);}
        void once(){tasks.removeFirst().run();}
    }
    private static void finish(SpatialRoads client,Worker worker){
        for(int i=0;client.deriving()&&i<12;i++){if(!worker.tasks.isEmpty())worker.once();client.epoch();}
        check(!client.deriving(),"saved collision input did not converge");
    }
    private static List<RoadGraph.Segment> input(){
        try(var stream=AsyncMaskOrderVerification.class.getResourceAsStream("/async-mask-order-collision.nbt")){
            if(stream==null)throw new AssertionError("saved mask-order regression input is missing");
            var data=NbtIo.readCompressed(stream);var tags=data.getList("Initial",Tag.TAG_COMPOUND);var roads=new ArrayList<RoadGraph.Segment>();
            for(int i=0;i<tags.size();i++)roads.add(GraphStorage.readSegment(tags.getCompound(i)));
            check(roads.size()==86,"saved failing input lost a road");
            check(roads.stream().map(r->r.edge().id()).distinct().count()==86&&roads.stream().allMatch(r->r.edge().id().hashCode()==0),"regression must retain all distinct colliding UUIDs");
            return List.copyOf(roads);
        }catch(IOException e){throw new AssertionError("cannot load saved mask-order regression",e);}
    }
    private static void same(SpatialRoads client,Collection<RoadGraph.Segment> roads){
        var sync=new SpatialRoads();roads.forEach(sync::install);
        try{
            for(var road:roads){
                var id=road.edge().id();var path=sync.ribbon(id);var lanes=sync.laneMasks(id);var opening=sync.mouthPaint(id);var gore=sync.goreMasks(id);
                check(client.laneMasks(id).equals(lanes),"same source lanes have a history-dependent subtraction order: "+id);
                check(client.mouthPaint(id).equals(opening),"same mouth masks have a history-dependent subtraction order: "+id);
                var expected=lanes.isEmpty()&&opening.isEmpty()&&gore.isEmpty()?null:
                    new JunctionFaces(path,road.edge().profile(),RoadPaint.strips(road,sync.get(id).ribbon(),path,sync.railApproaches(road,path).windows()),lanes,opening,gore);
                var actual=client.preparedSurface(id);
                check(Objects.equals(expected==null?null:expected.quads(),actual==null?null:actual.quads()),"saved collision input still changes actual worker faces: "+id);
                check(client.goreMasks(id).equals(gore),"saved collision input changed gore masks");
                check(client.fixtures(id).equals(sync.fixtures(id)),"saved collision input changed fixtures");
                check(client.roadsideContacts(id).equals(sync.roadsideContacts(id)),"saved collision input changed solid contacts");
            }
        }finally{sync.close();}
    }
    private static void scenario(List<RoadGraph.Segment> all,boolean reverse){
        var worker=new Worker();var client=new SpatialRoads(worker);
        var roads=new LinkedHashMap<UUID,RoadGraph.Segment>();for(var road:all)roads.put(road.edge().id(),road);
        // Different chunk arrival orders are normal. Exercise both directions so
        // immutable-set iteration salts cannot hide a colliding-bucket mismatch.
        for(int i=0;i<all.size();i++)client.install(all.get(reverse?all.size()-1-i:i));
        try{
            client.epoch();finish(client,worker);same(client,roads.values());
            var first=all.get(0);var id=first.edge().id();
            var changed=new RoadGraph.Segment(first.start(),first.end(),first.edge().withPaintPhase(first.edge().paintPhase()+1));
            client.install(changed);roads.put(id,changed);client.epoch();
            var last=all.get(all.size()-1);client.remove(last.edge().id());roads.remove(last.edge().id());
            var again=new RoadGraph.Segment(first.start(),first.end(),first.edge().withPaintPhase(first.edge().paintPhase()+2));
            client.install(again);roads.put(id,again);client.epoch();
            check(worker.tasks.size()==1&&client.derivedBacklog()<=2,"saved edits stopped coalescing");
            worker.once();client.epoch();check(client.derivedDiscarded()==1,"saved stale snapshot was published");
            finish(client,worker);same(client,roads.values());
            check(roads.size()==85&&client.preparedSurface(last.edge().id())==null,"saved removed road was resurrected");
        }finally{client.close();}
    }
    public static int run(){
        checks=0;var all=input();scenario(all,false);scenario(all,true);
        System.out.println("Async deterministic mask order: 86 saved roads, forward/reverse install, edit/edit/remove, "+checks+" checks");
        return checks;
    }
    public static void main(String[] args){run();}
    private AsyncMaskOrderVerification(){}
}
