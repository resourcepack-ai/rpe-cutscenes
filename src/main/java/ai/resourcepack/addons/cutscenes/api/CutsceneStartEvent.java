package ai.resourcepack.addons.cutscenes.api;

import ai.resourcepack.addons.cutscenes.wire.SceneWire;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

import java.util.List;

/**
 * A scene is about to play. Nothing has changed for the viewers yet;
 * cancelling leaves them as they are.
 */
public final class CutsceneStartEvent extends Event implements Cancellable {
    private static final HandlerList HANDLERS = new HandlerList();
    private final SceneWire.Scene scene;
    private final List<Player> viewers;
    private final boolean preview;
    private boolean cancelled;

    public CutsceneStartEvent(SceneWire.Scene scene, List<Player> viewers, boolean preview) {
        this.scene = scene;
        this.viewers = List.copyOf(viewers);
        this.preview = preview;
    }

    public SceneWire.Scene scene() {
        return scene;
    }

    public List<Player> viewers() {
        return viewers;
    }

    /** True for Play on server from the editor: the scene is not the saved one. */
    public boolean preview() {
        return preview;
    }

    @Override
    public boolean isCancelled() {
        return cancelled;
    }

    @Override
    public void setCancelled(boolean cancel) {
        this.cancelled = cancel;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
