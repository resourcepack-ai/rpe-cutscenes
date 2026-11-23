package ai.resourcepack.addons.cutscenes.api;

import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

/**
 * A scene's own {@code event} moment: the author put a named point on the
 * timeline for other plugins to act on ("door_opens", "boss_roars"). Not
 * cancellable; the scene goes on regardless.
 */
public final class CutsceneEvent extends Event {
    private static final HandlerList HANDLERS = new HandlerList();
    private final CutsceneRun run;
    private final String name;

    public CutsceneEvent(CutsceneRun run, String name) {
        this.run = run;
        this.name = name;
    }

    public CutsceneRun run() {
        return run;
    }

    /** The name the author gave it. */
    public String name() {
        return name;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
