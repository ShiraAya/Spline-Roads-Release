package com.sora.splineroads.editor;

import java.util.UUID;

/** Client transaction state shared by immediate batches and asynchronously planned node edits. */
public final class NodeBatchReview {
    public enum Phase { IDLE, PREPARING, READY, COMMITTING }
    private Phase phase=Phase.IDLE;
    private UUID draft,job;
    private long request=-1;

    public Phase phase(){return phase;}
    public boolean active(){return phase!=Phase.IDLE;}
    public boolean ready(){return phase==Phase.READY;}
    public boolean committing(){return phase==Phase.COMMITTING;}
    public UUID job(){return job;}
    public UUID begin(long request){
        if(active())throw new IllegalStateException("旧节点预览尚未结束");
        this.request=request;draft=UUID.randomUUID();phase=Phase.PREPARING;return draft;
    }
    public boolean queued(long request,UUID job){
        if(this.request!=request||phase!=Phase.PREPARING)return false;
        this.job=java.util.Objects.requireNonNull(job);return true;
    }
    public boolean ready(long request){
        if(this.request!=request||phase!=Phase.PREPARING)return false;
        phase=Phase.READY;return true;
    }
    public void submit(long request){
        if(!ready())throw new IllegalStateException("整批节点预览尚未就绪");
        this.request=request;phase=Phase.COMMITTING;
    }
    public void failed(long request){
        if(this.request==request&&active())phase=Phase.PREPARING;
    }
    public void complete(long request){if(this.request==request)clear();}
    /** The nonce also cancels a server job whose reply has not reached the client yet. */
    public UUID abandon(){
        if(committing())return null;
        var old=draft;clear();return old;
    }
    private void clear(){phase=Phase.IDLE;draft=job=null;request=-1;}
}
