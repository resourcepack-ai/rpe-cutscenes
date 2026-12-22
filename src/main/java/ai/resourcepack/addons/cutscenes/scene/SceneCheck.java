package ai.resourcepack.addons.cutscenes.scene;

import ai.resourcepack.addons.cutscenes.text.Messages;
import ai.resourcepack.addons.cutscenes.play.Gait;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import java.util.HashSet;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The checks a scene must pass before it is played or written, the same ones
 * the cutscene editor makes (and the same limits, by the
 * same names). Studio checks what its editor sends; this end checks again,
 * because a file on a server can be edited by hand and a pulled scene came
 * over the network.
 *
 * <p>Run over the raw JSON rather than the Gson classes, because Gson turns a
 * wrong type into a default (a string tick becomes an exception, a missing
 * list becomes null) and the question here is exactly what the file said.
 */
public final class SceneCheck {
    private SceneCheck() {
    }

    /** The longest a scene may be: ten minutes. */
    public static final int MAX_SCENE_TICKS = 20 * 60 * 10;
    public static final int MAX_ACTORS = 120;
    public static final int MAX_CAMERAS = 32;
    public static final int MAX_KEYS = 2000;
    public static final int MAX_ITEMS = 2000;

    /** An actor's or a camera's id. */
    public static final Pattern ID = Pattern.compile("^[A-Za-z0-9_.-]{1,48}$");
    /** A scene's id, which is also its file name. */
    public static final Pattern SCENE_ID = Pattern.compile("^[a-z0-9_-]{1,48}$");

    private static final String[] LISTS = {"actors", "cameras", "shots", "screen", "events", "markers"};

    private static boolean vec(JsonElement v) {
        if (v == null || !v.isJsonArray()) return false;
        JsonArray a = v.getAsJsonArray();
        if (a.size() != 3) return false;
        for (JsonElement n : a) {
            if (!number(n) || !Double.isFinite(n.getAsDouble())) return false;
        }
        return true;
    }

    private static boolean number(JsonElement v) {
        return v != null && v.isJsonPrimitive() && ((JsonPrimitive) v).isNumber();
    }

    private static boolean tick(JsonElement v) {
        return tick(v, MAX_SCENE_TICKS);
    }

    private static boolean tick(JsonElement v, int max) {
        if (!number(v)) return false;
        double d = v.getAsDouble();
        return d == Math.rint(d) && d >= 0 && d <= max;
    }

    private static String keysOk(JsonElement keys, String where) {
        if (keys == null || !keys.isJsonArray()) return Messages.line("no-keys", "id", where);
        JsonArray a = keys.getAsJsonArray();
        if (a.size() > MAX_KEYS) return Messages.line("too-many-keys", "id", where);
        for (JsonElement k : a) {
            if (!k.isJsonObject() || !tick(k.getAsJsonObject().get("t")) || !vec(k.getAsJsonObject().get("pos"))) {
                return Messages.line("bad-key", "id", where);
            }
        }
        return null;
    }

    private static String str(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e != null && e.isJsonPrimitive() && ((JsonPrimitive) e).isString() ? e.getAsString() : null;
    }

    /**
     * Checks a scene's shape.
     *
     * @param id the id it must have: its file name, or the session's scene
     * @return null when it is fine, else the sentence to refuse it with
     */
    public static String check(JsonElement raw, String id) {
        if (raw == null || !raw.isJsonObject()) return Messages.line("not-a-scene");
        JsonObject s = raw.getAsJsonObject();
        if (!number(s.get("format")) || s.get("format").getAsDouble() != Gait.SCENE_FORMAT) {
            return Messages.line("wrong-format", "format", Gait.SCENE_FORMAT);
        }
        if (id != null && !id.equals(str(s, "id"))) return Messages.line("wrong-scene", "scene", id);
        if (!tick(s.get("length")) || s.get("length").getAsDouble() < 1) return Messages.line("bad-length");
        JsonElement areaEl = s.get("area");
        if (areaEl == null || !areaEl.isJsonObject()) return Messages.line("no-area");
        JsonObject area = areaEl.getAsJsonObject();
        if (str(area, "world") == null || !vec(area.get("min")) || !vec(area.get("max"))) return Messages.line("no-area");
        JsonElement settings = s.get("settings");
        if (settings == null || !settings.isJsonObject()) return Messages.line("no-settings");
        for (String list : LISTS) {
            JsonElement l = s.get(list);
            if (l == null || !l.isJsonArray()) return Messages.line("no-list", "list", list);
        }
        JsonArray actors = s.getAsJsonArray("actors");
        JsonArray cameras = s.getAsJsonArray("cameras");
        if (actors.size() > MAX_ACTORS) return Messages.line("too-many-actors", "most", MAX_ACTORS);
        if (cameras.size() > MAX_CAMERAS) return Messages.line("too-many-cameras", "most", MAX_CAMERAS);
        Set<String> ids = new HashSet<>();
        for (JsonElement ae : actors) {
            if (!ae.isJsonObject()) return Messages.line("actor-no-id");
            JsonObject a = ae.getAsJsonObject();
            String aid = str(a, "id");
            if (aid == null || !ID.matcher(aid).matches()) return Messages.line("actor-no-id");
            if (!ids.add(aid)) return Messages.line("same-id", "id", aid);
            String bad = keysOk(a.get("path"), aid);
            if (bad != null) return bad;
            JsonElement clips = a.get("clips");
            if (clips == null || !clips.isJsonArray() || clips.getAsJsonArray().size() > MAX_ITEMS) {
                return Messages.line("too-many-clips", "id", aid);
            }
            for (JsonElement c : clips.getAsJsonArray()) {
                if (!c.isJsonObject() || !tick(c.getAsJsonObject().get("t")) || str(c.getAsJsonObject(), "kind") == null) {
                    return Messages.line("bad-clip", "id", aid);
                }
            }
        }
        for (JsonElement ce : cameras) {
            if (!ce.isJsonObject()) return Messages.line("camera-no-id");
            JsonObject c = ce.getAsJsonObject();
            String cid = str(c, "id");
            if (cid == null || !ID.matcher(cid).matches()) return Messages.line("camera-no-id");
            if (!ids.add(cid)) return Messages.line("same-id", "id", cid);
            String bad = keysOk(c.get("path"), cid);
            if (bad != null) return bad;
        }
        for (String list : new String[]{"shots", "screen", "events", "markers"}) {
            JsonArray items = s.getAsJsonArray(list);
            if (items.size() > MAX_ITEMS) return Messages.line("too-many", "list", list);
            for (JsonElement item : items) {
                if (!item.isJsonObject() || !tick(item.getAsJsonObject().get("t"))) return Messages.line("no-time", "list", list);
            }
        }
        return null;
    }
}
