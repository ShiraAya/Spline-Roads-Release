package com.sora.splineroads.editor.client;

import java.util.function.IntSupplier;

/** A visible installed signal needs one light sample per world tick, independent of frame rate. */
final class TickLightCache {
    private long tick;
    private boolean sampled;
    private int light;
    int get(long now,IntSupplier read){
        if(!sampled||tick!=now){light=read.getAsInt();tick=now;sampled=true;}
        return light;
    }
    void invalidate(){sampled=false;}
}
