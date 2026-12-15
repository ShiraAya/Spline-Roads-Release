package com.sora.splineroads.editor.client;

import com.sora.splineroads.graph.*;
import java.lang.management.ManagementFactory;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.LongToIntFunction;
import net.minecraft.core.BlockPos;

/** Dynamic light lifetime and signal-clock equivalence, without a graphics context. */
public final class DynamicRenderVerification {
    private static int checks;
    private static volatile long sink;
    private static void require(boolean ok,String reason){checks++;if(!ok)throw new AssertionError(reason);}

    /** fix4's TreeSet algorithm is retained only here as an independent behavioural oracle. */
    private static int previousLamp(TrafficSignals signal,UUID port,long time,boolean left){
        var mount=signal.mounts().get(port);
        if(!signal.enabled()||mount==null||left&&mount.leftLanes().isEmpty())return 0;
        var phases=new TreeSet<Integer>();
        for(var value:signal.mounts().values())phases.add(value.phase());
        long slot=(signal.green()+signal.yellow()+signal.allRed())*20L;
        long period=phases.size()*slot;
        long at=Math.floorMod(Math.floorMod(time,period)+signal.offset()*20L,period);
        if(at/slot!=phases.headSet(mount.phase()).size())return 0;
        long tick=at%slot;
        if(!mount.leftLanes().isEmpty()){
            if(!left)return tick<signal.green()*10L?1:0;
            if(tick<signal.green()*10L)return 0;
        }
        return tick<signal.green()*20L?1:tick<(signal.green()+signal.yellow())*20L?2:0;
    }
    private static int previousWalk(TrafficSignals signal,UUID port,long time){
        var mount=signal.mounts().get(port);
        return signal.enabled()&&mount!=null&&mount.crossing()&&previousLamp(signal,port,time,false)==0&&previousLamp(signal,port,time,true)==0?1:0;
    }
    private static TrafficSignals clock(int mask,int green,int yellow,int red,int offset,boolean enabled,int copies){
        var mounts=new LinkedHashMap<UUID,TrafficSignals.Mount>();
        for(int phase=0;phase<8;phase++)if((mask&(1<<phase))!=0)for(int duplicate=0;duplicate<copies;duplicate++){
            int id=phase*copies+duplicate;
            // F/R lane identifiers exercise both directional mappings; only their
            // membership matters to the established protected-left clock rules.
            Set<String> left=duplicate%2==0?Set.of():Set.of((phase%2==0?"F":"R")+phase);
            mounts.put(new UUID(mask,id),new TrafficSignals.Mount(phase,10+(id%3),id%3!=0,left));
        }
        return new TrafficSignals(enabled,green,yellow,red,offset,mounts);
    }
    private static void equivalent(TrafficSignals clock,long time){
        for(var port:clock.mounts().keySet()){
            for(boolean left:new boolean[]{false,true}){
                int old=previousLamp(clock,port,time,left),now=clock.lamp(port,time,left);
                checks++;if(old!=now)throw new AssertionError("Lamp phase differs at time="+time+", port="+port+", left="+left+": "+old+" / "+now);
            }
            int old=previousWalk(clock,port,time),now=clock.pedestrian(port,time);
            checks++;if(old!=now)throw new AssertionError("Pedestrian phase differs at time="+time+", port="+port+": "+old+" / "+now);
        }
        var missing=new UUID(-1,-1);
        require(clock.lamp(missing,time,false)==0&&clock.lamp(missing,time,true)==0&&clock.pedestrian(missing,time)==0,
                "An unknown approach remains red without constructing an empty cycle");
    }
    private static void phases(){
        int before=checks;
        int[][] timings={{5,0,0,-86400},{20,3,1,0},{7,0,10,17},{120,10,10,86400}};
        // Every possible nonempty subset of legal phases includes sparse and
        // repeated phase IDs, in addition to the usual consecutive four arms.
        for(int mask=1;mask<256;mask++){
            var timing=timings[mask%timings.length];
            var clock=clock(mask,timing[0],timing[1],timing[2],timing[3],true,2);
            long slot=(clock.green()+clock.yellow()+clock.allRed())*20L,period=Integer.bitCount(mask)*slot;
            var times=new TreeSet<Long>(List.of(Long.MIN_VALUE,Long.MAX_VALUE,-period-1,-period,-1L,0L,1L,period-1,period,period+1));
            for(int phase=0;phase<Integer.bitCount(mask);phase++)for(long boundary:new long[]{0,clock.green()*10L,clock.green()*20L,(clock.green()+clock.yellow())*20L,slot})
                for(long delta:new long[]{-1,0,1})times.add(phase*slot+boundary-clock.offset()*20L+delta);
            for(long time:times)equivalent(clock,time);
        }
        for(var clock:List.of(TrafficSignals.NONE,clock(0,20,3,1,0,true,2),clock(255,20,3,1,0,false,4),clock(255,20,3,1,-17,true,4)))
            for(long time:new long[]{Long.MIN_VALUE,-1921,-1,0,1,199,200,399,400,459,460,479,480,1920,Long.MAX_VALUE})equivalent(clock,time);
        for(int invalid:new int[]{-1,8,32,Integer.MIN_VALUE,Integer.MAX_VALUE}){
            boolean rejected=false;
            try{new TrafficSignals.Mount(invalid,10);}catch(IllegalArgumentException expected){rejected=true;}
            require(rejected,"Mount constructor rejects phase IDs outside 0..7, including old-data reconstruction");
        }
        System.out.println("Signal clock equivalence: "+(checks-before)+" checks across every legal phase subset, duplicates, left/straight/pedestrian, offsets and signed time boundaries");
    }

    private static void lightLifetimes()throws ReflectiveOperationException{
        var cache=new TickPositionLightCache();var world=new Object();var other=new Object();
        var reads=new AtomicInteger();var value=new AtomicInteger(0);
        LongToIntFunction read=position->{reads.incrementAndGet();return value.get()^(int)(position^(position>>>32));};
        long origin=BlockPos.asLong(-1,-64,-17);
        int first=cache.get(world,10,origin,read);
        for(int frame=0;frame<20;frame++)require(cache.get(world,10,origin,read)==first,"Packed light is stable within one world tick");
        require(reads.get()==1,"Rendering many frames creates only one light query for a cached text position");
        value.set(0x00f000f0);
        require(cache.get(world,11,origin,read)==(value.get()^(int)(origin^(origin>>>32)))&&reads.get()==2,"Next tick refreshes day/night or block light");
        cache.get(other,11,origin,read);
        require(reads.get()==3,"A different world at the same game time cannot reuse the previous world's light");
        cache.get(world,11,origin,read);
        require(reads.get()==4,"Returning to a previous world also refreshes its sample");
        cache.get(world,10,origin,read);
        require(reads.get()==5,"Time rollback does not resurrect a stale earlier-tick entry");
        cache.clear();cache.get(world,10,origin,read);
        require(reads.get()==6,"Resource reload or renderer reset refreshes even the same world and tick");

        var points=new ArrayList<Long>();
        for(int x=-160;x<160;x++)for(int y:new int[]{-64,-1,0,63,127,319})points.add(BlockPos.asLong(x,y,x*37-4));
        points.add(BlockPos.asLong(29_999_999,319,-29_999_999));
        points.add(BlockPos.asLong(-29_999_999,-64,29_999_999));
        LongToIntFunction exact=position->(int)(position^(position>>>32));
        // More positions than slots forces replacements. Full-key comparison
        // must keep colliding x/y/z cells correct instead of sharing their light.
        for(int round=0;round<3;round++)for(long key:points){
            require(cache.get(world,12,key,exact)==exact.applyAsInt(key),"Cache collisions never substitute another block's light");
            long shifted=key^0x1000000000000000L;
            require(cache.get(world,12,shifted,exact)==exact.applyAsInt(shifted),"All packed coordinate bits participate in cache identity");
        }
        var generation=TickPositionLightCache.class.getDeclaredField("generation");generation.setAccessible(true);
        generation.setInt(cache,-1);
        cache.clear();value.set(1234);
        require(cache.get(world,12,origin,read)==(value.get()^(int)(origin^(origin>>>32))),"Generation wrap clears old slot stamps");
        require(generation.getInt(cache)==1,"Generation zero is reserved for empty entries");
        cache.clear();value.set(0);
        int before=reads.get();cache.get(world,Long.MIN_VALUE,0,read);cache.get(world,Long.MIN_VALUE,0,read);
        require(reads.get()==before+1,"Zero packed light and minimum signed tick remain valid cached values");
    }

    private static List<Gantries.Inscription> labels(){
        var result=new ArrayList<Gantries.Inscription>();
        var cfg=new TollStation.Config("采光测试站",true,false,false,false,new TollStation.Direction(2,2,1,2),new TollStation.Direction(2,2,1,1),3,4,4,6);
        for(int station=0;station<64;station++){
            var a=new RoadGraph.Node(new UUID(0,station*2),new Point3((station%8)*37.5-150,-60,(station/8)*37.5-150));
            var b=new RoadGraph.Node(new UUID(0,station*2+1),a.position().add(new Point3(28,0,0)));
            var curve=RoadCurve.line(a.position(),b.position());
            var edge=new RoadGraph.Edge(new UUID(1,station),new UUID(1,0),a.id(),b.id(),curve.out(),curve.in(),cfg.section(TollStation.Zone.CORE),5)
                    .withToll(new TollStation.Piece(cfg,TollStation.Zone.CORE,0,1,true));
            var road=new RoadGraph.Segment(a,b,edge);
            result.addAll(TollFurniture.build(road,road.ribbon()).signs());
        }
        return List.copyOf(result);
    }
    private static void lightWork(){
        var labels=labels();var cache=new TickPositionLightCache();var world=new Object();var reads=new AtomicInteger();var current=new AtomicInteger();
        var position=new BlockPos.MutableBlockPos();
        LongToIntFunction read=key->{reads.incrementAndGet();return (int)(key^(key>>>32))^current.get();};
        long oldReads=0;
        for(int tick=0;tick<20;tick++){
            current.set(tick*0x10001);
            for(int frame=0;frame<6;frame++)for(var label:labels){
                var p=label.center();long key=position.set(p.x(),p.y(),p.z()).asLong();
                int expected=(int)(key^(key>>>32))^current.get();
                require(cache.get(world,tick,key,read)==expected,"Cached light matches the original per-frame read at each real inscription position");
                oldReads++;
            }
        }
        require(reads.get()<oldReads/2,"The real toll-label scene materially reduces repeated light reads despite bounded-cache collisions");
        System.out.println("Visible text lighting, "+labels.size()+" real toll inscriptions x 20 ticks x 6 renders/tick: "+oldReads+" -> "+reads.get()+" light reads; fixed "+TickPositionLightCache.CAPACITY+" slots, same tick-by-tick values (not FPS)");
    }
    private static long calculate(TrafficSignals signal,List<UUID> ports,int count,boolean previous){
        long total=0;
        for(int i=0;i<count;i++){
            var port=ports.get(i%ports.size());long time=i/ports.size()-2000;
            // Measure the complete straight-signal path on both sides; no
            // left-lane early return may depend on a map's iteration order.
            total+=previous?previousLamp(signal,port,time,false):signal.lamp(port,time,false);
        }
        sink=total;return total;
    }
    private static void allocations(){
        var platform=ManagementFactory.getThreadMXBean();
        if(!(platform instanceof com.sun.management.ThreadMXBean bean)||!bean.isThreadAllocatedMemorySupported())return;
        if(!bean.isThreadAllocatedMemoryEnabled())bean.setThreadAllocatedMemoryEnabled(true);
        var clock=clock(255,20,3,1,17,true,4);var ports=new ArrayList<>(clock.mounts().keySet());
        ports.sort(Comparator.naturalOrder());
        for(int i=0;i<4;i++){calculate(clock,ports,20_000,true);calculate(clock,ports,20_000,false);}
        int count=80_000;long thread=Thread.currentThread().getId();
        long before=bean.getThreadAllocatedBytes(thread);long original=calculate(clock,ports,count,true);long oldBytes=bean.getThreadAllocatedBytes(thread)-before;
        before=bean.getThreadAllocatedBytes(thread);long current=calculate(clock,ports,count,false);long newBytes=bean.getThreadAllocatedBytes(thread)-before;
        require(original==current,"Allocation comparison consumes identical signal states");
        // Allocation observations are diagnostic, not JVM-dependent build gates.
        System.out.println("Signal phase allocation probe, "+count+" straight queries / 32 stably ordered approaches / 8 phases: "+oldBytes+" -> "+newBytes+" current-thread bytes after warmup (identical workload; JVM/JIT-dependent allocation measurement, not FPS)");
    }
    public static int run(){
        checks=0;phases();
        try{lightLifetimes();}catch(ReflectiveOperationException ex){throw new AssertionError(ex);}
        lightWork();allocations();return checks;
    }
    public static void main(String[] args){System.out.println("Dynamic render verification: "+run()+" checks passed");}
    private DynamicRenderVerification(){}
}
