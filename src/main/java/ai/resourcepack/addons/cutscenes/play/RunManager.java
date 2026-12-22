package ai.resourcepack.addons.cutscenes.play;

import ai.resourcepack.addons.cutscenes.text.Messages;
import ai.resourcepack.addons.cutscenes.CutscenesPlugin;
import ai.resourcepack.addons.cutscenes.api.CutsceneEndEvent;
import ai.resourcepack.addons.cutscenes.api.CutsceneRun;
import ai.resourcepack.addons.cutscenes.api.CutsceneStartEvent;
import ai.resourcepack.addons.cutscenes.api.Cutscenes;
import ai.resourcepack.addons.cutscenes.scene.Scenes;
import ai.resourcepack.addons.cutscenes.wire.SceneWire;
import ai.resourcepack.common.scheduler.Tasks;
import ai.resourcepack.engine.api.event.DialogClickEvent;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.PluginCommand;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.plugin.EventExecutor;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Every run playing, who is in which, and the {@link Cutscenes} service other
 * plugins reach them through. Also the listener that keeps a viewer in their
 * scene (Paper's "stop spectating" cancelled, the spectator teleport menu
 * refused) and puts them back if they leave, or if the server stopped while
 * they watched.
 */
public final class RunManager implements Cutscenes, Listener {
    private final CutscenesPlugin plugin;
    private final List<Run> runs = new CopyOnWriteArrayList<>();
    private final Map<UUID, Run> byViewer = new ConcurrentHashMap<>();
    private Map<String, EmoteFiles.Emote> ownEmotes = Map.of();

    public RunManager(CutscenesPlugin plugin) {
        this.plugin = plugin;
    }

    /** Reads the built-in emotes' lengths, which the gait and the clips are timed by. */
    public void load() {
        ownEmotes = EmoteFiles.own(plugin);
    }

    Map<String, EmoteFiles.Emote> ownEmotes() {
        return ownEmotes;
    }

    // ------------------------------------------------------------------ Cutscenes

    @Override
    public List<String> ids() {
        return plugin.scenes().ids();
    }

    @Override
    public Optional<SceneWire.Scene> scene(String id) {
        return plugin.scenes().get(id).map(Scenes.Entry::scene);
    }

    @Override
    public Optional<CutsceneRun> play(String id, Collection<? extends Player> viewers) {
        Optional<Scenes.Entry> entry = plugin.scenes().get(id);
        if (entry.isEmpty()) return Optional.empty();
        return start(entry.get().scene(), viewers, null, false, null).map(r -> r);
    }

    @Override
    public Optional<CutsceneRun> play(String id, Collection<? extends Player> viewers, Location at) {
        Optional<Scenes.Entry> entry = plugin.scenes().get(id);
        if (entry.isEmpty()) return Optional.empty();
        if (at != null && !Anchor.portable(entry.get().scene())) {
            plugin.getLogger().warning(Messages.console("no-anchor", "scene", id));
            return Optional.empty();
        }
        return start(entry.get().scene(), viewers, at, false, null).map(r -> r);
    }

    /** The scene after another: at the same place when both were played away from home and it can be, else at home. */
    Optional<Run> playNext(String id, Collection<? extends Player> viewers, Location at) {
        Optional<Scenes.Entry> entry = plugin.scenes().get(id);
        if (entry.isEmpty()) return Optional.empty();
        Location where = at != null && Anchor.portable(entry.get().scene()) ? at : null;
        return start(entry.get().scene(), viewers, where, false, null);
    }

    @Override
    public Optional<CutsceneRun> runOf(Player player) {
        return runOfInternal(player).map(r -> r);
    }

    Optional<Run> runOfInternal(Player player) {
        return player == null ? Optional.empty() : Optional.ofNullable(byViewer.get(player.getUniqueId()));
    }

    @Override
    public Collection<? extends CutsceneRun> runs() {
        return Collections.unmodifiableList(runs);
    }

    /** Play on server from the editor: an unsaved scene, for the player who opened it. */
    public void preview(Player opener, SceneWire.Scene scene, Set<String> allowedCommands) {
        start(scene, List.of(opener), null, true, allowedCommands);
    }

    private Optional<Run> start(SceneWire.Scene scene, Collection<? extends Player> who, Location at, boolean preview, Set<String> allowed) {
        World world = at != null ? at.getWorld() : scene.area == null ? null : Bukkit.getWorld(scene.area.world);
        if (world == null) {
            plugin.getLogger().warning(Messages.console("world-not-loaded", "scene", scene.id, "value", (scene.area == null ? "?" : scene.area.world)));
            return Optional.empty();
        }
        List<Player> viewers = new ArrayList<>();
        for (Player p : who) {
            if (p != null && p.isOnline() && !viewers.contains(p)) viewers.add(p);
        }
        if (viewers.isEmpty()) return Optional.empty();
        CutsceneStartEvent ask = new CutsceneStartEvent(scene, viewers, preview);
        Bukkit.getPluginManager().callEvent(ask);
        if (ask.isCancelled()) return Optional.empty();
        for (Player p : viewers) {
            Run old = byViewer.get(p.getUniqueId());
            if (old != null) old.leave(p, CutsceneEndEvent.Cause.STOPPED);
        }
        Run run = new Run(plugin, this, scene, world, at, preview, allowed);
        if (!run.start(viewers)) return Optional.empty();
        runs.add(run);
        for (Player p : run.viewers()) byViewer.put(p.getUniqueId(), run);
        return Optional.of(run);
    }

    void forget(Player p) {
        byViewer.remove(p.getUniqueId());
    }

    void ended(Run run) {
        runs.remove(run);
        byViewer.values().removeIf(r -> r == run);
    }

    /** Ends every run, putting everybody back. */
    public void stopAll() {
        for (Run r : List.copyOf(runs)) r.end(CutsceneEndEvent.Cause.STOPPED);
    }

    /** Stops a player's run for them alone. False when they were not watching one. */
    public boolean stop(Player p) {
        Run r = byViewer.get(p.getUniqueId());
        if (r == null) return false;
        r.leave(p, CutsceneEndEvent.Cause.STOPPED);
        return true;
    }

    /** A viewer skips: as the scene's skipMode says (they leave, it ends for all, or it is their vote). */
    public boolean skip(Player p) {
        Run r = byViewer.get(p.getUniqueId());
        if (r == null) return false;
        return r.requestSkip(p);
    }

    // ------------------------------------------------------------------ keeping viewers in

    /** Registers the listeners, Paper's spectator event by reflection (Spigot has none; the run re-attaches every tick there). */
    public void register() {
        Bukkit.getPluginManager().registerEvents(this, plugin);
        try {
            @SuppressWarnings("unchecked")
            Class<? extends Event> stop = (Class<? extends Event>) Class.forName(
                    "com.destroystokyo.paper.event.player.PlayerStopSpectatingEntityEvent");
            EventExecutor executor = (listener, event) -> {
                if (!stop.isInstance(event) || !(event instanceof Cancellable c)) return;
                Player p = ((org.bukkit.event.player.PlayerEvent) event).getPlayer();
                Run r = byViewer.get(p.getUniqueId());
                if (r != null && !r.switching) c.setCancelled(true);
            };
            Bukkit.getPluginManager().registerEvent(stop, this, EventPriority.NORMAL, executor, plugin, false);
        } catch (ClassNotFoundException | ClassCastException ignored) {
            // Spigot.
        }
    }

    public void unregister() {
        HandlerList.unregisterAll(this);
    }

    // ------------------------------------------------------------------ jumps a dialog offered

    /**
     * The marker each player's dialog has just offered: a click on a button
     * running {@code /cutscene jump <marker>}, which RP Engine recognises as a
     * click because the dialog that player was shown holds exactly it.
     * {@code /cutscene jump} is everybody's, because that is what a scene's
     * dialog buttons run, so without this any viewer could type a jump to a
     * scene's last marker and skip a scene that may not be skipped, past its
     * branches, into the commands it runs when it is over.
     */
    private final Map<UUID, Offered> offered = new ConcurrentHashMap<>();

    private record Offered(String marker, long at) {}

    /** An offer is for the command the click is about to run, not for later. */
    private static final long OFFER_MS = 5_000;

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDialogClick(DialogClickEvent event) {
        for (String command : clickedCommands(event)) {
            String[] words = command.trim().split("\\s+");
            if (words.length != 3 || !"jump".equalsIgnoreCase(words[1]) || !isOurCommand(words[0])) continue;
            offered.put(event.getPlayer().getUniqueId(), new Offered(words[2], System.currentTimeMillis()));
        }
    }

    /**
     * What the click runs: its command, or for a button with several
     * ({@code rp run <key>}, which RP Engine then runs one by one without a
     * click of their own) each of them, read from the dialog by that key.
     */
    private List<String> clickedCommands(DialogClickEvent event) {
        String[] words = event.command().trim().split("\\s+");
        if (words.length == 3 && "run".equalsIgnoreCase(words[1])) {
            String several = plugin.engine().dialogs().info(event.dialog())
                    .map(info -> info.consoleCommands().get(words[2]))
                    .orElse(null);
            if (several != null) {
                List<String> out = new ArrayList<>();
                for (String line : several.split("\n")) out.add(line.startsWith("/") ? line.substring(1) : line);
                return out;
            }
        }
        return List.of(event.command());
    }

    private boolean isOurCommand(String label) {
        String name = label.toLowerCase(Locale.ROOT);
        int colon = name.indexOf(':');
        if (colon >= 0) name = name.substring(colon + 1);
        PluginCommand ours = plugin.getCommand("cutscene");
        if (ours == null) return false;
        if (name.equalsIgnoreCase(ours.getName())) return true;
        for (String alias : ours.getAliases()) {
            if (name.equalsIgnoreCase(alias)) return true;
        }
        return false;
    }

    /** Whether a dialog has just offered {@code p} a jump to {@code marker}. Used up either way. */
    public boolean takeOffer(Player p, String marker) {
        Offered o = offered.remove(p.getUniqueId());
        return o != null && o.marker().equalsIgnoreCase(marker) && System.currentTimeMillis() - o.at() < OFFER_MS;
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        offered.remove(event.getPlayer().getUniqueId());
        Run r = byViewer.get(event.getPlayer().getUniqueId());
        if (r != null) r.leave(event.getPlayer(), CutsceneEndEvent.Cause.QUIT);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onJoin(PlayerJoinEvent event) {
        Player p = event.getPlayer();
        for (Run r : runs) r.hideFromNewcomer(p);
        Stranded.State state = plugin.stranded().read(p.getUniqueId());
        if (state == null) return;
        // The server stopped while they watched: put them back as they were before it.
        Tasks.onLater(plugin, p, () -> {
            if (!p.isOnline() || byViewer.containsKey(p.getUniqueId())) return;
            Stranded.restore(p, state);
            Location back = Stranded.location(state);
            if (back != null) Stage.move(p, back);
            plugin.stranded().forget(p.getUniqueId());
            plugin.messages().send(p, "stranded-restored");
        }, 2L);
    }

    @EventHandler(ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent event) {
        if (event.getCause() != PlayerTeleportEvent.TeleportCause.SPECTATE) return;
        Run r = byViewer.get(event.getPlayer().getUniqueId());
        if (r != null && !r.switching) event.setCancelled(true);
    }

    /**
     * An actor never catches fire on its own: a zombie or a skeleton in a
     * daytime scene would burn in the sun, which it does as a real mob with
     * its AI off. One that should burn says so ({@code onFire}), which is
     * visual fire and never this event.
     */
    @EventHandler(ignoreCancelled = true)
    public void onCombust(org.bukkit.event.entity.EntityCombustEvent event) {
        if (Stage.isOurs(event.getEntity())) event.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onGameMode(PlayerGameModeChangeEvent event) {
        Run r = byViewer.get(event.getPlayer().getUniqueId());
        if (r != null && !r.switching && event.getNewGameMode() != GameMode.SPECTATOR) event.setCancelled(true);
    }
}
