package ai.resourcepack.addons.cutscenes.edit;

import ai.resourcepack.addons.cutscenes.CutscenesPlugin;
import ai.resourcepack.addons.cutscenes.scene.SceneCheck;
import ai.resourcepack.addons.cutscenes.scene.Scenes;
import ai.resourcepack.addons.cutscenes.text.Text;
import ai.resourcepack.addons.cutscenes.wire.EditWire;
import ai.resourcepack.addons.cutscenes.wire.SceneWire;
import ai.resourcepack.common.scheduler.Tasks;
import ai.resourcepack.engine.api.BuiltPack;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.GZIPOutputStream;

/**
 * {@code /cutscene edit}: Studio's cutscene editor on one scene, through an
 * ordinary edit session of kind {@code cutscene}.
 *
 * <p>Opening sends the scene file as it is, and promises three kinds of asset
 * by SHA-1: the area as it stands now ({@link Capture}), the catalogue of what
 * a scene can name ({@link CatalogueBuilder}), and the server's packs, so the
 * editor draws with the same art. Studio answers a link for the player and a
 * pull token for this end; the assets then go straight into Studio's bucket
 * through presigned PUTs, off every server thread.
 *
 * <p>Then a poll every three seconds, off the main thread, which watches two
 * counters. {@code revision} moves when the author presses Send to server: the
 * scene is pulled, checked, and written over {@code scenes/<id>.json}.
 * {@code playRevision} moves on Play on server: the scene is fetched and played
 * for whoever opened the session, and not written anywhere.
 *
 * <p>The HTTP contract is Studio's routes under {@code /api/rpengine/session}.
 */
public final class EditSessions {
    private static final long POLL_TICKS = 60L;
    private static final long MAX_ANSWER = 8L * 1024 * 1024;
    private static final long MAX_PACK = 200L * 1024 * 1024;
    private static final int MAX_PACKS = 6;
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

    private static final class Live {
        final String id;
        final String pullToken;
        final Instant expires;
        final String scene;
        final UUID opener;
        volatile int applied;
        volatile int played;
        volatile boolean busy;

        Live(String id, String pullToken, Instant expires, String scene, UUID opener, int applied) {
            this.id = id;
            this.pullToken = pullToken;
            this.expires = expires;
            this.scene = scene;
            this.opener = opener;
            this.applied = applied;
        }
    }

    private final CutscenesPlugin plugin;
    private final Map<String, Live> sessions = new ConcurrentHashMap<>();
    private final HttpClient http = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();
    private Tasks.Handle poller;

    public EditSessions(CutscenesPlugin plugin) {
        this.plugin = plugin;
    }

    private String base() throws IOException {
        String url = plugin.settings().editUrl();
        url = url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
        URI uri;
        try {
            uri = URI.create(url);
        } catch (IllegalArgumentException e) {
            throw new IOException("edit.url is not a URL");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (scheme.equals("https") || (scheme.equals("http") && local(uri.getHost()))) return url;
        throw new IOException("edit.url must start with https:// (http:// only for localhost)");
    }

    private static boolean local(String host) {
        if (host == null) return false;
        String h = host.toLowerCase(Locale.ROOT);
        return h.equals("localhost") || h.equals("127.0.0.1") || h.equals("[::1]") || h.equals("::1");
    }

    private String userAgent() {
        return "RPECutscenes/" + plugin.getDescription().getVersion();
    }

    // ------------------------------------------------------------------ opening

    /** Opens the editor on a scene. Main thread. */
    public void open(CommandSender sender, Scenes.Entry entry) {
        SceneWire.Scene scene = entry.scene();
        World world = Bukkit.getWorld(scene.area.world);
        if (world == null) {
            plugin.messages().send(sender, "no-world", "world", scene.area.world);
            return;
        }
        int[] hard = ai.resourcepack.addons.cutscenes.text.Settings.HARD_MAX;
        for (int i = 0; i < 3; i++) {
            if (scene.area.max[i] - scene.area.min[i] + 1 > hard[i] || scene.area.max[i] < scene.area.min[i]) {
                plugin.messages().send(sender, "edit-failed", "reason", "the scene's area is larger than "
                        + hard[0] + " x " + hard[1] + " x " + hard[2] + "; /cutscene resize it first");
                return;
            }
        }
        // One session per scene: a second /cutscene edit replaces the first.
        for (Live live : List.copyOf(sessions.values())) {
            if (live.scene.equals(scene.id)) close(live);
        }
        plugin.messages().send(sender, "edit-opening", "scene", scene.id);
        UUID opener = sender instanceof Player p ? p.getUniqueId() : null;
        String openerName = sender instanceof Player p ? p.getName() : null;
        JsonObject sceneJson = entry.json().deepCopy();

        CatalogueBuilder.Built catalogue = CatalogueBuilder.build(plugin);
        // How this scene has been watched, for the editor's timeline.
        catalogue.catalogue().stats = plugin.stats().of(scene.id).wire();
        List<Path> packFiles = new ArrayList<>();
        List<String> bundles = new ArrayList<>();
        for (BuiltPack pack : plugin.engine().packs().all()) {
            if (packFiles.size() >= MAX_PACKS) break;
            Path file = plugin.engine().packs().readable(pack.bundle()).map(BuiltPack::file).orElse(pack.file());
            if (file == null || !Files.isRegularFile(file)) continue;
            packFiles.add(file);
            bundles.add(pack.bundle());
        }
        Capture.area(plugin, world, scene.area.min, scene.area.max).whenComplete((snapshot, error) -> {
            if (error != null) {
                Tasks.global(plugin, () -> plugin.messages().send(sender, "edit-failed", "reason", String.valueOf(error.getMessage())));
                return;
            }
            // Already off the main thread here.
            try {
                CatalogueBuilder.fetchSkins(catalogue);
                byte[] snapBytes = gzip(GSON.toJson(snapshot));
                byte[] catBytes = gzip(GSON.toJson(catalogue.catalogue()));
                Map<String, Object> uploads = new LinkedHashMap<>();
                String snapSha = sha1(snapBytes);
                String catSha = sha1(catBytes);
                uploads.put(snapSha, snapBytes);
                uploads.put(catSha, catBytes);
                List<EditWire.CutscenePack> packs = new ArrayList<>();
                for (int i = 0; i < packFiles.size(); i++) {
                    Path file = packFiles.get(i);
                    long size = Files.size(file);
                    if (size <= 0 || size > MAX_PACK) continue;
                    EditWire.CutscenePack p = new EditWire.CutscenePack();
                    p.sha1 = sha1(file);
                    p.size = size;
                    p.bundle = bundles.get(i);
                    packs.add(p);
                    uploads.putIfAbsent(p.sha1, file);
                }

                EditWire.Open request = new EditWire.Open();
                request.client = userAgent();
                request.kind = "cutscene";
                request.label = scene.id;
                request.minecraftVersion = Capture.minecraftVersion();
                request.cutscene = new EditWire.Cutscene();
                request.cutscene.id = scene.id;
                request.cutscene.scene = sceneJson;
                request.cutscene.snapshot = snapSha;
                request.cutscene.catalogue = catSha;
                request.cutscene.packs = packs;
                request.cutscene.opener = openerName;
                EditWire.Opened opened = GSON.fromJson(send("POST", "/api/rpengine/session", GSON.toJson(request), null),
                        EditWire.Opened.class);
                String link = opened == null || opened.url == null ? "" : opened.url;
                if (!link.startsWith("https://") && !link.startsWith("http://")) throw new IOException("Studio answered with no link");
                Live live = new Live(opened.id, opened.pullToken, parse(opened.expiresAt), scene.id, opener, opened.revision);
                sessions.put(live.id, live);
                ensurePolling();
                Tasks.global(plugin, () -> tellLink(sender, scene.id, link));
                upload(live, uploads);
                Tasks.global(plugin, () -> plugin.messages().send(sender, "edit-uploaded", "scene", scene.id));
            } catch (Exception e) {
                Tasks.global(plugin, () -> plugin.messages().send(sender, "edit-failed", "reason", String.valueOf(e.getMessage())));
            }
        });
    }

    private void tellLink(CommandSender sender, String scene, String link) {
        // The link goes in as a click event, never into MiniMessage: it came over the network.
        Component button = plugin.messages().component("edit-link-button")
                .clickEvent(ClickEvent.openUrl(link))
                .hoverEvent(HoverEvent.showText(Component.text(link)));
        Component line = plugin.messages().component("edit-link", "scene", scene).append(Component.space()).append(button);
        Text.send(sender, line);
        plugin.messages().send(sender, "edit-link-note");
    }

    /** Asks for presigned URLs and PUTs each asset there. Off the main thread. */
    private void upload(Live live, Map<String, Object> uploads) throws Exception {
        List<Map<String, Object>> assets = new ArrayList<>();
        for (Map.Entry<String, Object> e : uploads.entrySet()) {
            long size = e.getValue() instanceof byte[] b ? b.length : Files.size((Path) e.getValue());
            assets.add(Map.of("sha1", e.getKey(), "size", size));
        }
        JsonObject answer = GSON.fromJson(send("POST", "/api/rpengine/session/" + live.id + "/assets",
                GSON.toJson(Map.of("assets", assets)), live.pullToken), JsonObject.class);
        if (answer == null || !answer.has("uploads")) return;
        for (JsonElement u : answer.getAsJsonArray("uploads")) {
            JsonObject o = u.getAsJsonObject();
            String sha = o.get("sha1").getAsString();
            String url = o.get("url").getAsString();
            Object what = uploads.get(sha);
            if (what == null || !(url.startsWith("https://") || url.startsWith("http://"))) continue;
            HttpRequest.BodyPublisher body = what instanceof byte[] b
                    ? HttpRequest.BodyPublishers.ofByteArray(b)
                    : HttpRequest.BodyPublishers.ofFile((Path) what);
            // Exactly the declared length and nothing else signed: the URL signs content-length only.
            HttpRequest put = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofMinutes(10))
                    .PUT(body)
                    .build();
            HttpResponse<Void> r = http.send(put, HttpResponse.BodyHandlers.discarding());
            if (r.statusCode() >= 300) throw new IOException("uploading " + sha.substring(0, 8) + " answered HTTP " + r.statusCode());
        }
    }

    // ------------------------------------------------------------------ polling

    private synchronized void ensurePolling() {
        if (poller != null) return;
        poller = Tasks.asyncTimer(plugin, this::tick, POLL_TICKS, POLL_TICKS);
    }

    private void tick() {
        Instant now = Instant.now();
        for (Live live : List.copyOf(sessions.values())) {
            if (live.expires.isBefore(now)) {
                sessions.remove(live.id);
                tell(live, "edit-expired", "scene", live.scene);
                continue;
            }
            if (live.busy) continue;
            live.busy = true;
            try {
                EditWire.Status status = GSON.fromJson(send("GET", "/api/rpengine/session/" + live.id, null, live.pullToken),
                        EditWire.Status.class);
                if (status == null) continue;
                if (status.revision > live.applied) {
                    EditWire.Pull pull = GSON.fromJson(send("GET", "/api/rpengine/session/" + live.id + "/files", null, live.pullToken),
                            EditWire.Pull.class);
                    if (pull != null && pull.cutscene != null) {
                        int revision = pull.revision;
                        live.applied = Math.max(revision, status.revision);
                        Tasks.global(plugin, () -> applySave(live, pull.cutscene));
                    }
                }
                int playRevision = status.playRevision == null ? 0 : status.playRevision;
                if (playRevision > live.played) {
                    JsonObject play = GSON.fromJson(send("GET", "/api/rpengine/session/" + live.id + "/play", null, live.pullToken),
                            JsonObject.class);
                    live.played = playRevision;
                    if (play != null && play.has("scene")) {
                        if (play.has("revision")) live.played = Math.max(playRevision, play.get("revision").getAsInt());
                        JsonElement scene = play.get("scene");
                        Tasks.global(plugin, () -> applyPlay(live, scene));
                    }
                }
            } catch (Gone gone) {
                sessions.remove(live.id);
                tell(live, "edit-expired", "scene", live.scene);
            } catch (Exception e) {
                // A network blip: asked again next time round.
            } finally {
                live.busy = false;
            }
        }
        synchronized (this) {
            if (sessions.isEmpty() && poller != null) {
                poller.cancel();
                poller = null;
            }
        }
    }

    /** The scene the author sent: checked, kept in its own area, written. Main thread. */
    private void applySave(Live live, JsonObject pulled) {
        Scenes.Entry before = plugin.scenes().get(live.scene).orElse(null);
        if (before == null) {
            tell(live, "edit-scene-gone", "scene", live.scene);
            return;
        }
        JsonObject json = pulled.deepCopy();
        boolean moved = keepArea(json, before.json());
        String problem = SceneCheck.check(json, live.scene);
        if (problem != null) {
            tell(live, "edit-refused", "scene", live.scene, "reason", problem);
            return;
        }
        Set<String> added = new HashSet<>(commands(json));
        added.removeAll(commands(before.json()));
        try {
            Scenes.Entry saved = plugin.scenes().save(live.scene, json);
            plugin.skins().prepare(saved.scene());
            plugin.triggers().rebuild();
        } catch (IOException e) {
            tell(live, "edit-refused", "scene", live.scene, "reason", String.valueOf(e.getMessage()));
            return;
        }
        tell(live, "edit-saved", "scene", live.scene);
        if (moved) tell(live, "edit-area-kept", "scene", live.scene);
        for (String c : added) {
            tell(live, "edit-new-command", "command", c);
            plugin.getLogger().info("Scene " + live.scene + " was edited to run, as the console: " + c);
        }
    }

    /** Play on server: the scene as it stands in the editor, for the opener, not saved. Main thread. */
    private void applyPlay(Live live, JsonElement raw) {
        Player opener = live.opener == null ? null : Bukkit.getPlayer(live.opener);
        if (opener == null) {
            plugin.getLogger().info("Play on server for " + live.scene + " ignored: whoever opened it is not online.");
            return;
        }
        Scenes.Entry before = plugin.scenes().get(live.scene).orElse(null);
        if (before == null || raw == null || !raw.isJsonObject()) return;
        JsonObject json = raw.getAsJsonObject().deepCopy();
        keepArea(json, before.json());
        Scenes.Entry entry;
        try {
            entry = Scenes.parse(json, live.scene);
        } catch (IOException e) {
            plugin.messages().send(opener, "edit-refused", "scene", live.scene, "reason", String.valueOf(e.getMessage()));
            return;
        }
        // A preview never runs console commands the saved file does not already run:
        // the link is the only credential the editor has, and a save is what says so out loud.
        Set<String> allowed = new HashSet<>(commands(before.json()));
        plugin.skins().prepare(entry.scene());
        plugin.runs().preview(opener, entry.scene(), allowed);
    }

    /** Puts the stored area back on a scene from the editor: the area is chosen in game, with the wand. */
    private static boolean keepArea(JsonObject scene, JsonObject stored) {
        JsonElement area = stored.get("area");
        if (area == null) return false;
        boolean moved = !area.equals(scene.get("area"));
        scene.add("area", area.deepCopy());
        return moved;
    }

    /**
     * Every console command a scene runs: its command events, and what it runs
     * once it is over ({@code settings.after.commands}). A preview runs only
     * those the saved file already has, and a Send says any it adds.
     */
    static List<String> commands(JsonObject scene) {
        List<String> out = new ArrayList<>();
        JsonElement events = scene.get("events");
        if (events != null && events.isJsonArray()) {
            for (JsonElement e : events.getAsJsonArray()) {
                if (!e.isJsonObject()) continue;
                JsonObject o = e.getAsJsonObject();
                if (o.has("kind") && "command".equals(o.get("kind").getAsString()) && o.has("text")) out.add(o.get("text").getAsString());
            }
        }
        JsonElement settings = scene.get("settings");
        if (settings != null && settings.isJsonObject()) {
            JsonElement after = settings.getAsJsonObject().get("after");
            if (after != null && after.isJsonObject()) {
                JsonElement list = after.getAsJsonObject().get("commands");
                if (list != null && list.isJsonArray()) {
                    for (JsonElement c : list.getAsJsonArray()) {
                        if (c.isJsonPrimitive()) out.add(c.getAsString());
                    }
                }
            }
        }
        return out;
    }

    private void tell(Live live, String key, String... pairs) {
        Tasks.global(plugin, () -> {
            Player p = live.opener == null ? null : Bukkit.getPlayer(live.opener);
            plugin.messages().send(p != null ? p : Bukkit.getConsoleSender(), key, pairs);
        });
    }

    // ------------------------------------------------------------------ closing

    /** Closes every session a player opened, or every session for console. Answers how many. */
    public int close(CommandSender sender) {
        UUID who = sender instanceof Player p ? p.getUniqueId() : null;
        int n = 0;
        for (Live live : List.copyOf(sessions.values())) {
            if (who == null || who.equals(live.opener)) {
                close(live);
                n++;
            }
        }
        return n;
    }

    private void close(Live live) {
        sessions.remove(live.id);
        Tasks.async(plugin, () -> {
            try {
                send("DELETE", "/api/rpengine/session/" + live.id, null, live.pullToken);
            } catch (Exception ignored) {
                // It expires by itself.
            }
        });
    }

    /** Hangs up every session, waiting a moment for each. Called as the plugin disables. */
    public void shutdown() {
        if (poller != null) poller.cancel();
        for (Live live : List.copyOf(sessions.values())) {
            try {
                HttpRequest r = HttpRequest.newBuilder(URI.create(base() + "/api/rpengine/session/" + live.id))
                        .timeout(Duration.ofSeconds(3))
                        .header("User-Agent", userAgent())
                        .header("Authorization", "Bearer " + live.pullToken)
                        .DELETE().build();
                http.send(r, HttpResponse.BodyHandlers.discarding());
            } catch (Exception ignored) {
                // It expires by itself.
            }
        }
        sessions.clear();
    }

    public int open() {
        return sessions.size();
    }

    /** Whether an editor is open on a scene: its next Send replaces the file. */
    public boolean openFor(String scene) {
        for (Live l : sessions.values()) {
            if (l.scene.equals(scene)) return true;
        }
        return false;
    }

    // ------------------------------------------------------------------ HTTP

    private static final class Gone extends Exception {
    }

    private String send(String method, String path, String body, String token) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(base() + path))
                .timeout(Duration.ofSeconds(60))
                .header("User-Agent", userAgent())
                .header("Accept", "application/json");
        if (token != null) b.header("Authorization", "Bearer " + token);
        if (body != null) {
            b.header("Content-Type", "application/json");
            b.method(method, HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
        } else {
            b.method(method, HttpRequest.BodyPublishers.noBody());
        }
        HttpResponse<InputStream> r = http.send(b.build(), HttpResponse.BodyHandlers.ofInputStream());
        int code = r.statusCode();
        String text = read(r.body());
        if (code == 404 || code == 410) throw new Gone();
        if (code >= 400) {
            String error = "HTTP " + code;
            try {
                EditWire.Failure f = GSON.fromJson(text, EditWire.Failure.class);
                if (f != null && f.error != null) error = f.error;
            } catch (RuntimeException ignored) {
                // Not JSON: the status says enough.
            }
            throw new IOException(error);
        }
        return text;
    }

    private static String read(InputStream in) throws IOException {
        try (in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            long total = 0;
            while ((n = in.read(buf)) > 0) {
                total += n;
                if (total > MAX_ANSWER) throw new IOException("answer too big");
                out.write(buf, 0, n);
            }
            return out.toString(StandardCharsets.UTF_8);
        }
    }

    static byte[] gzip(String json) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (GZIPOutputStream gz = new GZIPOutputStream(out)) {
            gz.write(json.getBytes(StandardCharsets.UTF_8));
        }
        return out.toByteArray();
    }

    static String sha1(byte[] data) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(data));
    }

    static String sha1(Path file) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-1");
        try (InputStream in = Files.newInputStream(file)) {
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
        }
        return HexFormat.of().formatHex(md.digest());
    }

    private static Instant parse(String iso) {
        try {
            return Instant.parse(iso);
        } catch (Exception e) {
            return Instant.now().plusSeconds(3 * 3600);
        }
    }
}
