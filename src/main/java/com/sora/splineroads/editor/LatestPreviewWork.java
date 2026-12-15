package com.sora.splineroads.editor;

import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/** Netty only retires input tokens; all graph/world work remains on the server thread.
 * A commit seals its preceding input so later previews cannot jump across a mutation. */
final class LatestPreviewWork {
    static final class Ticket {
        final UUID owner,draft;
        private final AtomicBoolean cancelled=new AtomicBoolean();
        Ticket(UUID owner,UUID draft){this.owner=owner;this.draft=draft;}
        boolean current(){return !cancelled.get();}
    }
    private final ConcurrentHashMap<UUID,Ticket> pending=new ConcurrentHashMap<>();
    private static final ThreadLocal<Ticket> running=new ThreadLocal<>();
    Ticket offer(UUID owner,UUID draft){
        var next=new Ticket(owner,draft);
        pending.compute(owner,(key,old)->{if(old!=null)old.cancelled.set(true);return next;});
        return next;
    }
    void cancel(UUID owner,UUID draft){
        pending.computeIfPresent(owner,(key,old)->{
            if(draft!=null&&!draft.equals(old.draft))return old;
            old.cancelled.set(true);return null;
        });
    }
    /** Earlier input still executes in queue order, but is no longer replaceable by later input. */
    void seal(UUID owner){pending.remove(owner);}
    void clear(){for(var ticket:pending.values())ticket.cancelled.set(true);pending.clear();}
    boolean run(Ticket ticket,Runnable action){return execute(ticket,action);}
    static boolean execute(Ticket ticket,Runnable action){
        if(!ticket.current())return false;
        var previous=running.get();running.set(ticket);
        try{check();action.run();check();return true;}
        catch(Cancelled ignored){return false;/* The newer request owns the eventual preview reply. */}
        finally{if(previous==null)running.remove();else running.set(previous);}
    }
    static Ticket currentTicket(){return running.get();}
    static void check(){var ticket=running.get();if(ticket!=null&&!ticket.current())throw new Cancelled();}
    private static final class Cancelled extends RuntimeException {
        Cancelled(){super(null,null,false,false);}
    }
}
