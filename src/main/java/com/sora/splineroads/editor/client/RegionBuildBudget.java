package com.sora.splineroads.editor.client;

import java.util.function.LongSupplier;

/** A soft render-thread deadline: an indivisible first build always makes progress. */
final class RegionBuildBudget {
    static final long FRAME_NANOS=4_000_000L;
    static final int PRIORITY_WAIT_FRAMES=8;
    private final long allowance;
    private final LongSupplier clock;
    private long started;
    private int builds;

    RegionBuildBudget(){this(FRAME_NANOS,System::nanoTime);}
    RegionBuildBudget(long allowance,LongSupplier clock){
        if(allowance<0)throw new IllegalArgumentException("Negative build allowance");
        this.allowance=allowance;this.clock=clock;
    }
    void begin(){started=clock.getAsLong();builds=0;}
    boolean admit(){
        if(builds!=0&&clock.getAsLong()-started>=allowance)return false;
        builds++;return true;
    }
    /** Admission grants one resumable step even when visibility preparation
     * already spent the deadline. Do not add a second time gate inside the
     * caller that would admit a cold region without ever advancing it. */
    boolean advance(Runnable work){
        if(!admit())return false;
        work.run();return true;
    }
    int builds(){return builds;}
    long elapsed(){return clock.getAsLong()-started;}
    long deadline(){return started+allowance;}

    /** Nearby fresh work leads; old visible work becomes FIFO so a stream of new
     * near-camera roads cannot indefinitely postpone one already waiting. */
    static int compare(long frame,long queuedA,double distanceA,long queuedB,double distanceB){
        return compare(frame,queuedA,0,distanceA,queuedB,0,distanceB);
    }
    /** Old resumable jobs rotate after each attempt. One waiting for a worker
     * or buffer slot must not repeatedly take the only guaranteed step while
     * the later job holding that slot never gets to finish its upload. */
    static int compare(long frame,long queuedA,long attemptedA,double distanceA,long queuedB,long attemptedB,double distanceB){
        boolean oldA=frame-queuedA>=PRIORITY_WAIT_FRAMES,oldB=frame-queuedB>=PRIORITY_WAIT_FRAMES;
        if(oldA!=oldB)return oldA?-1:1;
        if(oldA){
            int attempt=Long.compare(attemptedA,attemptedB);if(attempt!=0)return attempt;
            int age=Long.compare(queuedA,queuedB);if(age!=0)return age;
        }
        int distance=Double.compare(distanceA,distanceB);
        return distance!=0?distance:Long.compare(queuedA,queuedB);
    }
}
