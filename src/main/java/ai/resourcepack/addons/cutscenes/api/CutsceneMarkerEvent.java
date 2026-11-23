package ai.resourcepack.addons.cutscenes.api;

import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

/** A run's clock reached a marker, by playing past it or by a jump. Not cancellable. */
public final class CutsceneMarkerEvent extends Event {
    private static final HandlerList HANDLERS = new HandlerList();
    private final CutsceneRun run;
    private final String marker;

    public CutsceneMarkerEvent(CutsceneRun run, String marker) {
        this.run = run;
        this.marker = marker;
    }

    public CutsceneRun run() {
        return run;
    }

    public String marker() {
        return marker;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
