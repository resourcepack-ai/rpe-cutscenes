package ai.resourcepack.addons.cutscenes.scene;

import ai.resourcepack.addons.cutscenes.text.Messages;
import ai.resourcepack.addons.cutscenes.wire.SceneWire;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

/**
 * The scene files, {@code plugins/RPECutscenes/scenes/<id>.json}, one scene
 * each in the shape Studio's cutscene wire describes ({@link SceneWire.Scene}).
 *
 * <p>Each is kept twice in memory: the JSON as the file holds it, which is
 * what goes to the editor and back (so a field this build does not know yet
 * survives a round trip), and the parsed scene, which is what plays.
 *
 * <p>Writes are whole or not at all: a temporary file beside the real one,
 * then a move over it, so a crash mid-write leaves the old scene rather than
 * half a new one.
 */
public final class Scenes {
    public static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();
    private static final Gson PRETTY = new GsonBuilder().disableHtmlEscaping().setPrettyPrinting().create();

    /** A scene as loaded. */
    public record Entry(SceneWire.Scene scene, JsonObject json) {
    }

    private final Path folder;
    private final Logger log;
    private final Map<String, Entry> scenes = new ConcurrentHashMap<>();

    public Scenes(Path folder, Logger log) {
        this.folder = folder;
        this.log = log;
    }

    public Path folder() {
        return folder;
    }

    /** Reads every scene file again. Answers the problems, one line per file that would not load. */
    public List<String> load() {
        List<String> problems = new ArrayList<>();
        Map<String, Entry> fresh = new TreeMap<>();
        try {
            Files.createDirectories(folder);
            try (DirectoryStream<Path> files = Files.newDirectoryStream(folder, "*.json")) {
                for (Path file : files) {
                    String name = file.getFileName().toString();
                    String id = name.substring(0, name.length() - ".json".length());
                    try {
                        fresh.put(id, read(file, id));
                    } catch (IOException | RuntimeException e) {
                        problems.add(name + ": " + e.getMessage());
                    }
                }
            }
        } catch (IOException e) {
            problems.add("scenes/: " + e.getMessage());
        }
        scenes.clear();
        scenes.putAll(fresh);
        for (String p : problems) log.warning(Messages.console("scene-not-loaded", "problem", p));
        return problems;
    }

    private static Entry read(Path file, String id) throws IOException {
        if (!SceneCheck.SCENE_ID.matcher(id).matches()) {
            throw new IOException(Messages.line("bad-file-name"));
        }
        JsonElement raw = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8));
        return parse(raw, id);
    }

    /** Checks and parses a scene; throws with the reason it is refused. */
    public static Entry parse(JsonElement raw, String id) throws IOException {
        String problem = SceneCheck.check(raw, id);
        if (problem != null) throw new IOException(problem);
        JsonObject json = raw.getAsJsonObject();
        SceneWire.Scene scene;
        try {
            scene = GSON.fromJson(json, SceneWire.Scene.class);
        } catch (RuntimeException e) {
            throw new IOException(Messages.line("wrong-type", "error", e.getMessage()));
        }
        return new Entry(scene, json);
    }

    public Optional<Entry> get(String id) {
        return id == null ? Optional.empty() : Optional.ofNullable(scenes.get(id));
    }

    public List<String> ids() {
        List<String> ids = new ArrayList<>(scenes.keySet());
        Collections.sort(ids);
        return ids;
    }

    public List<Entry> all() {
        List<Entry> all = new ArrayList<>();
        for (String id : ids()) all.add(scenes.get(id));
        return all;
    }

    /** Writes a scene that is already a Gson object. */
    public Entry save(SceneWire.Scene scene) throws IOException {
        return save(scene.id, GSON.toJsonTree(scene).getAsJsonObject());
    }

    /** Checks and writes a scene's JSON as it is, and holds it. */
    public Entry save(String id, JsonObject json) throws IOException {
        Entry entry = parse(json, id);
        Files.createDirectories(folder);
        Path file = folder.resolve(id + ".json");
        Path part = folder.resolve(id + ".json.part");
        Files.writeString(part, PRETTY.toJson(json), StandardCharsets.UTF_8);
        try {
            Files.move(part, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(part, file, StandardCopyOption.REPLACE_EXISTING);
        }
        scenes.put(id, entry);
        return entry;
    }

    public boolean delete(String id) throws IOException {
        scenes.remove(id);
        return Files.deleteIfExists(folder.resolve(id + ".json"));
    }
}
