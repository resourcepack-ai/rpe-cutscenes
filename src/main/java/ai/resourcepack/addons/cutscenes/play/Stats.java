package ai.resourcepack.addons.cutscenes.play;

import ai.resourcepack.addons.cutscenes.text.Messages;
import ai.resourcepack.addons.cutscenes.CutscenesPlugin;
import ai.resourcepack.addons.cutscenes.api.CutsceneEndEvent;
import ai.resourcepack.addons.cutscenes.wire.SceneWire;
import ai.resourcepack.common.scheduler.Tasks;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * How each scene has been watched, one viewer at a time, in
 * {@code data/stats.yml}: how many started it, how many saw it to the end,
 * skipped, were stopped or left, and in which second each skip came. And which
 * scenes each player has watched to the end, in {@code data/watched.yml}, for
 * a branch's {@code seen:} test.
 *
 * <p>Previews from the editor are not counted. Written a few seconds after the
 * last change, off the main thread.
 */
public final class Stats {
    /** The longest a skip histogram grows: ten minutes of seconds, the longest a scene can be. */
    private static final int MAX_SECONDS = 600;

    /** One scene's counts. */
    public static final class Counts {
        public int plays;
        public int finished;
        public int skipped;
        public int stopped;
        public int quit;
        public final List<Integer> skipSeconds = new ArrayList<>();
        public String since;

        public SceneWire.SceneStats wire() {
            SceneWire.SceneStats s = new SceneWire.SceneStats();
            s.plays = plays;
            s.finished = finished;
            s.skipped = skipped;
            s.stopped = stopped;
            s.quit = quit;
            s.skipSeconds = new ArrayList<>(skipSeconds);
            s.since = since;
            return s;
        }
    }

    private final CutscenesPlugin plugin;
    private final File statsFile;
    private final File watchedFile;
    private final Map<String, Counts> scenes = new ConcurrentHashMap<>();
    private final Map<UUID, Set<String>> watched = new ConcurrentHashMap<>();
    private volatile boolean savePending;

    public Stats(CutscenesPlugin plugin) {
        this.plugin = plugin;
        this.statsFile = new File(plugin.getDataFolder(), "data/stats.yml");
        this.watchedFile = new File(plugin.getDataFolder(), "data/watched.yml");
        load();
    }

    /** A scene's counts, or empty ones (never stored) for a scene nobody watched. */
    public Counts of(String scene) {
        Counts c = scenes.get(scene);
        return c != null ? c : new Counts();
    }

    /** Whether a player has watched a scene to the end. */
    public boolean watched(UUID player, String scene) {
        Set<String> s = watched.get(player);
        return s != null && s.contains(scene);
    }

    void started(String scene) {
        counts(scene).plays++;
        changed();
    }

    /** One viewer left a run, at {@code tick}. */
    void left(String scene, UUID player, CutsceneEndEvent.Cause cause, int tick) {
        Counts c = counts(scene);
        switch (cause) {
            case FINISHED -> {
                c.finished++;
                watched.computeIfAbsent(player, k -> ConcurrentHashMap.newKeySet()).add(scene);
            }
            case SKIPPED -> {
                c.skipped++;
                int second = Math.max(0, Math.min(MAX_SECONDS - 1, tick / 20));
                synchronized (c.skipSeconds) {
                    while (c.skipSeconds.size() <= second) c.skipSeconds.add(0);
                    c.skipSeconds.set(second, c.skipSeconds.get(second) + 1);
                }
            }
            case STOPPED -> c.stopped++;
            case QUIT -> c.quit++;
        }
        changed();
    }

    /** Forgets a scene's counts. */
    public void reset(String scene) {
        scenes.remove(scene);
        changed();
    }

    private Counts counts(String scene) {
        return scenes.computeIfAbsent(scene, k -> {
            Counts c = new Counts();
            c.since = Instant.now().toString();
            return c;
        });
    }

    // ------------------------------------------------------------------ files

    private void load() {
        if (statsFile.isFile()) {
            YamlConfiguration y = YamlConfiguration.loadConfiguration(statsFile);
            for (String id : y.getKeys(false)) {
                ConfigurationSection s = y.getConfigurationSection(id);
                if (s == null) continue;
                Counts c = new Counts();
                c.plays = s.getInt("plays");
                c.finished = s.getInt("finished");
                c.skipped = s.getInt("skipped");
                c.stopped = s.getInt("stopped");
                c.quit = s.getInt("quit");
                c.skipSeconds.addAll(s.getIntegerList("skip-seconds"));
                c.since = s.getString("since");
                scenes.put(id, c);
            }
        }
        if (watchedFile.isFile()) {
            YamlConfiguration y = YamlConfiguration.loadConfiguration(watchedFile);
            for (String key : y.getKeys(false)) {
                try {
                    Set<String> set = ConcurrentHashMap.newKeySet();
                    set.addAll(y.getStringList(key));
                    watched.put(UUID.fromString(key), set);
                } catch (IllegalArgumentException ignored) {
                    // Not a player id.
                }
            }
        }
    }

    private void changed() {
        if (savePending) return;
        savePending = true;
        Tasks.globalLater(plugin, this::save, 100L);
    }

    /** Writes both files now (also on disable). */
    public void save() {
        savePending = false;
        YamlConfiguration s = new YamlConfiguration();
        for (Map.Entry<String, Counts> e : new HashMap<>(scenes).entrySet()) {
            Counts c = e.getValue();
            String k = e.getKey();
            s.set(k + ".plays", c.plays);
            s.set(k + ".finished", c.finished);
            s.set(k + ".skipped", c.skipped);
            s.set(k + ".stopped", c.stopped);
            s.set(k + ".quit", c.quit);
            synchronized (c.skipSeconds) {
                s.set(k + ".skip-seconds", new ArrayList<>(c.skipSeconds));
            }
            if (c.since != null) s.set(k + ".since", c.since);
        }
        YamlConfiguration w = new YamlConfiguration();
        for (Map.Entry<UUID, Set<String>> e : watched.entrySet()) {
            if (!e.getValue().isEmpty()) w.set(e.getKey().toString(), new ArrayList<>(e.getValue()));
        }
        String statsText = s.saveToString();
        String watchedText = w.saveToString();
        Runnable write = () -> {
            write(statsFile, statsText);
            write(watchedFile, watchedText);
        };
        if (plugin.isEnabled()) Tasks.async(plugin, write);
        else write.run();
    }

    private void write(File f, String text) {
        try {
            f.getParentFile().mkdirs();
            File part = new File(f.getPath() + ".part");
            Files.writeString(part.toPath(), text);
            Files.move(part.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException ex) {
            plugin.getLogger().warning(Messages.console("file-not-written", "file", f.getName(), "error", ex.getMessage()));
        }
    }
}
