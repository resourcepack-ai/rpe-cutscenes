package ai.resourcepack.addons.cutscenes.api;

import ai.resourcepack.addons.cutscenes.wire.SceneWire;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.plugin.RegisteredServiceProvider;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * RPE Cutscenes from another plugin: which scenes there are, and playing one.
 *
 * <pre>{@code
 * Cutscenes cutscenes = Cutscenes.get().orElseThrow();
 * cutscenes.play("intro", List.of(player)).ifPresent(run -> ...);
 * }</pre>
 *
 * <p>Registered with Bukkit's {@code ServicesManager} as the plugin enables.
 * Main thread for everything that plays or stops.
 */
public interface Cutscenes {

    /** The service, once RPECutscenes has enabled. */
    static Optional<Cutscenes> get() {
        RegisteredServiceProvider<Cutscenes> p = Bukkit.getServicesManager().getRegistration(Cutscenes.class);
        return p == null ? Optional.empty() : Optional.ofNullable(p.getProvider());
    }

    /** Every scene id, sorted. */
    List<String> ids();

    /**
     * A scene as its file holds it. The object is the one that plays: read it,
     * do not change it. Empty for an id with no scene.
     */
    Optional<SceneWire.Scene> scene(String id);

    /**
     * Plays a scene for these players, together. Players already watching a
     * scene leave that one first. Empty when there is no such scene, its
     * world is not loaded, nobody is left to watch, or a
     * {@link CutsceneStartEvent} listener cancelled it.
     */
    Optional<CutsceneRun> play(String id, Collection<? extends Player> viewers);

    /**
     * Plays a PORTABLE scene (one with an anchor, set in the editor) at a place:
     * the scene's anchor lands on {@code at}, in its world, and everything in
     * the scene keeps its place around it. With the scene's "turn with the
     * place" on, it is also turned to face {@code at}'s yaw. Null plays it in
     * its own area. Empty, as {@link #play(String, Collection)}, and also when
     * the scene has no anchor.
     */
    Optional<CutsceneRun> play(String id, Collection<? extends Player> viewers, Location at);

    /** The run a player is watching, if any. */
    Optional<CutsceneRun> runOf(Player player);

    /** Every run playing now. */
    Collection<? extends CutsceneRun> runs();
}
