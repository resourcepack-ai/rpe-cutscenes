package ai.resourcepack.addons.cutscenes.play;

import ai.resourcepack.addons.cutscenes.text.Messages;
import ai.resourcepack.addons.cutscenes.CutscenesPlugin;
import ai.resourcepack.addons.cutscenes.wire.SceneWire;
import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.reflect.TypeToken;
import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Emote keyframes this addon can read for the editor's preview: its own (the
 * gait cycles and presets in its jar) and every emote file in RP Engine's
 * content folders, which are the server owner's files in the documented
 * format (FORMAT.md, "Emotes"). The engine's API answers an emote's length and
 * whether it loops, not its keyframes, so an emote that arrived in a Studio
 * push is listed without them.
 */
public final class EmoteFiles {
    private EmoteFiles() {
    }

    private static final Gson GSON = new Gson();
    private static final Type ANIMATORS = new TypeToken<Map<String, Map<String, List<SceneWire.Keyframe>>>>() {}.getType();
    private static final Type ROOT = new TypeToken<Map<String, List<SceneWire.Keyframe>>>() {}.getType();

    /** One emote's keyframes. */
    public record Emote(double length, boolean loop, Map<String, Map<String, List<SceneWire.Keyframe>>> animators,
                        Map<String, List<SceneWire.Keyframe>> root) {
    }

    /** The emotes shipped in this jar. */
    public static Map<String, Emote> own(CutscenesPlugin plugin) {
        Map<String, Emote> out = new HashMap<>();
        try (InputStream in = plugin.getResource("content/cutscenes/emotes/cutscenes.json")) {
            if (in != null) read(JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)), out);
        } catch (IOException | RuntimeException e) {
            plugin.getLogger().warning(Messages.console("emotes-not-read", "error", e.getMessage()));
        }
        return out;
    }

    /** Every emote readable from files: the content folders', then this jar's (which win their own names). */
    public static Map<String, Emote> all(CutscenesPlugin plugin) {
        Map<String, Emote> out = new HashMap<>();
        Path content = plugin.engine().getDataFolder().toPath().resolve("content");
        if (Files.isDirectory(content)) {
            try (Stream<Path> files = Files.walk(content, 4)) {
                files.filter(p -> p.getParent() != null && p.getParent().getFileName().toString().equals("emotes"))
                        .filter(Files::isRegularFile)
                        .forEach(p -> readFile(p, out));
            } catch (IOException | RuntimeException ignored) {
                // An unreadable folder: those emotes go without keyframes.
            }
        }
        out.putAll(own(plugin));
        return out;
    }

    private static void readFile(Path file, Map<String, Emote> out) {
        String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
        try {
            String text = Files.readString(file, StandardCharsets.UTF_8);
            if (name.endsWith(".json")) {
                read(JsonParser.parseString(text), out);
            } else if (name.endsWith(".yml") || name.endsWith(".yaml")) {
                Object loaded = new Yaml().load(text);
                read(GSON.toJsonTree(loaded), out);
            }
        } catch (IOException | RuntimeException ignored) {
            // A file the engine itself will complain about, in its own words.
        }
    }

    static void read(JsonElement root, Map<String, Emote> out) {
        if (root == null || !root.isJsonObject()) return;
        for (Map.Entry<String, JsonElement> e : root.getAsJsonObject().entrySet()) {
            if (!e.getValue().isJsonObject()) continue;
            JsonObject o = e.getValue().getAsJsonObject();
            if (!o.has("animators")) continue;
            try {
                double length = o.has("length") ? o.get("length").getAsDouble() : 0;
                boolean loop = o.has("loop") && o.get("loop").getAsBoolean();
                Map<String, Map<String, List<SceneWire.Keyframe>>> animators = GSON.fromJson(o.get("animators"), ANIMATORS);
                Map<String, List<SceneWire.Keyframe>> r = o.has("root") ? GSON.fromJson(o.get("root"), ROOT) : null;
                Emote emote = new Emote(length, loop, animators, r);
                out.put(e.getKey(), emote);
                // RP Engine names an emote by its "name" when it has one (that is what
                // Emotes.ids() lists and Puppet.play takes), else by its key.
                if (o.has("name") && o.get("name").isJsonPrimitive()) out.putIfAbsent(o.get("name").getAsString(), emote);
            } catch (RuntimeException ignored) {
                // Not an emote this reader understands.
            }
        }
    }
}
