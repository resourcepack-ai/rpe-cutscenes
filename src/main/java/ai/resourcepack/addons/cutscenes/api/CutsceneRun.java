package ai.resourcepack.addons.cutscenes.api;

import ai.resourcepack.addons.cutscenes.wire.SceneWire;
import org.bukkit.entity.Player;

import java.util.List;

/** One scene playing for a group of viewers. Main thread. */
public interface CutsceneRun {

    /** The scene playing. Read it, do not change it. */
    SceneWire.Scene scene();

    /** Who is watching, in viewer-slot order. */
    List<Player> viewers();

    /** The run's clock, in ticks from the start. */
    int tick();

    /** Whether the clock is stopped, waiting on a dialog. */
    boolean paused();

    /** Whether it has ended. */
    boolean ended();

    /**
     * Moves the clock to a tick. The sounds, commands and other moments
     * between are skipped; where everything stands is worked out afresh.
     */
    void seek(int tick);

    /** Moves the clock to a marker, and starts it again if a dialog stopped it. False for no such marker. */
    boolean jump(String marker);

    /** Ends it now, with {@link CutsceneEndEvent.Cause#STOPPED}. */
    void stop();
}
