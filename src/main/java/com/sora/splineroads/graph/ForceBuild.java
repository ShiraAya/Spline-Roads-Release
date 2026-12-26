package com.sora.splineroads.graph;

/** Placement policy only. Never grants edit rights, changes entity collisions,
 * or makes stale revisions, invalid data or failed writes acceptable. */
public final class ForceBuild {
    private ForceBuild() {}
    private static volatile boolean force;

    // Replay an already authorized operation with its original placement
    // policy. The current server setting is never changed by an undo.
    private static final ThreadLocal<Boolean> historical = new ThreadLocal<>();
    public static boolean enabled() {
        Boolean override = historical.get();
        return override == null ? force : override;
    }
    public static Scope scope(boolean enabled) { return new Scope(enabled); }
    public static final class Scope implements AutoCloseable {
        private final Boolean previous;
        private Scope(boolean enabled) {
            previous = historical.get();
            historical.set(enabled);
        }
        @Override public void close() {
            if (previous == null) historical.remove();
            else historical.set(previous);
        }
    }

    /** Called by server world lifecycle and the clientbound settings packet. */
    public static void synchronize(boolean setting) { force = setting; }
}
