package com.sora.splineroads.editor;

import java.util.*;
import net.minecraft.server.MinecraftServer;

/** One budget across dimensions, players, both stacks and the construction task archive. */
final class HistoryRetention {
    static final int LIMIT=50;
    private static long clock;

    static synchronized void observe(long time){clock=Math.max(clock,time);}
    static synchronized long nextTime(){return clock=Math.max(System.currentTimeMillis(),clock+1);}

    static void trimWorld(MinecraftServer server){
        var stores=new ArrayList<GraphStorage>();
        server.getAllLevels().forEach(level->stores.add(GraphStorage.stored(level)));
        trim(stores);
    }

    static void trim(Collection<GraphStorage> stores){
        var times=new HashMap<UUID,Long>();
        for(var store:stores){
            store.history.collect(times);
            store.jobs.collectHistory(times);
            store.history.retentionChanged=false;store.jobs.retentionChanged=false;
        }
        if(times.size()<=LIMIT)return;
        var keep=new HashSet<UUID>();
        times.entrySet().stream().sorted(Map.Entry.<UUID,Long>comparingByValue().reversed()
                .thenComparing(Map.Entry.comparingByKey())).limit(LIMIT).forEach(e->keep.add(e.getKey()));
        for(var store:stores){
            boolean edits=store.history.retain(keep);
            if(store.jobs.retainHistory(keep)||edits)store.setDirty();
        }
    }

    private HistoryRetention(){}
}
