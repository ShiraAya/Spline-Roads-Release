package com.sora.splineroads.editor.client;

import java.util.Arrays;
import java.util.function.LongToIntFunction;

/** Fixed-size packed-light reuse for visible text at the same world position and tick. */
final class TickPositionLightCache {
    static final int CAPACITY=2048;
    private final long[] positions=new long[CAPACITY];
    private final int[] lights=new int[CAPACITY];
    private final int[] generations=new int[CAPACITY];
    private Object world;
    private long tick;
    private int generation;
    private boolean active;

    int get(Object source,long now,long position,LongToIntFunction read){
        if(!active||world!=source||tick!=now){
            world=source;tick=now;active=true;
            if(++generation==0){Arrays.fill(generations,0);generation=1;}
        }
        int first=slot(position),slot=first;
        // A few adjacent slots avoid repeated misses in a busy junction while
        // bounding both lookup work and memory even with adversarial positions.
        for(int probe=0;probe<4;probe++,slot=(slot+1)&(CAPACITY-1)){
            if(generations[slot]!=generation)return read(slot,position,read);
            if(positions[slot]==position)return lights[slot];
        }
        return read(first,position,read);
    }
    private int read(int slot,long position,LongToIntFunction read){
        int light=read.applyAsInt(position);
        positions[slot]=position;lights[slot]=light;generations[slot]=generation;
        return light;
    }
    private static int slot(long position){
        // Mix all packed x/y/z bits; a collision only replaces a cache entry.
        long hash=position*0x9e3779b97f4a7c15L;
        hash^=hash>>>32;hash^=hash>>>16;
        return (int)hash&(CAPACITY-1);
    }
    void clear(){world=null;active=false;}
}
