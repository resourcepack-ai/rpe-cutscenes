package ai.resourcepack.addons.cutscenes.api;

import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

/**
 * A run ended, after its viewers were put back. Not cancellable. One viewer
 * leaving a run others still watch (skipping, quitting) does not end it; this
 * fires when the last one goes or the run is stopped.
 */
public final class CutsceneEndEvent extends Event {
    private static final HandlerList HANDLERS = new HandlerList();

    /** Why it ended. */
    public enum Cause {
        /** It reached its length. */
        FINISHED,
        /** The last viewer held sneak to skip it. */
        SKIPPED,
        /** A command, the API or the plugin disabling stopped it. */
        STOPPED,
        /** The last viewer left the server. */
        QUIT
    }

    private final CutsceneRun run;
    private final Cause cause;

    public CutsceneEndEvent(CutsceneRun run, Cause cause) {
        this.run = run;
        this.cause = cause;
    }

    public CutsceneRun run() {
        return run;
    }

    public Cause cause() {
        return cause;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
