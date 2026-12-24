package ai.resourcepack.addons.cutscenes.command;

import ai.resourcepack.addons.cutscenes.text.Messages;
import ai.resourcepack.addons.cutscenes.CutscenesPlugin;
import ai.resourcepack.addons.cutscenes.api.CutsceneRun;
import ai.resourcepack.addons.cutscenes.area.Selections;
import ai.resourcepack.addons.cutscenes.play.Anchor;
import ai.resourcepack.addons.cutscenes.play.Stats;
import ai.resourcepack.addons.cutscenes.scene.NewScene;
import ai.resourcepack.addons.cutscenes.scene.SceneCheck;
import ai.resourcepack.addons.cutscenes.scene.Scenes;
import ai.resourcepack.addons.cutscenes.wire.SceneWire;
import ai.resourcepack.common.scheduler.Tasks;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

/** {@code /cutscene} (and {@code /cs}): every subcommand behind a permission of its own. */
public final class CutsceneCommand implements TabExecutor {

    /** Subcommand, its permission. */
    private static final String[][] SUBS = {
            {"wand", "cutscenes.wand"}, {"pos1", "cutscenes.pos1"}, {"pos2", "cutscenes.pos2"},
            {"create", "cutscenes.create"}, {"delete", "cutscenes.delete"}, {"list", "cutscenes.list"},
            {"info", "cutscenes.info"}, {"area", "cutscenes.area"}, {"resize", "cutscenes.resize"},
            {"edit", "cutscenes.edit"}, {"play", "cutscenes.play"}, {"stop", "cutscenes.stop"},
            {"skip", "cutscenes.skip"}, {"jump", "cutscenes.jump"}, {"record", "cutscenes.record"},
            {"stats", "cutscenes.stats"}, {"reload", "cutscenes.reload"},
    };

    private final CutscenesPlugin plugin;

    public CutsceneCommand(CutscenesPlugin plugin) {
        this.plugin = plugin;
    }

    private String perm(String sub) {
        for (String[] s : SUBS) {
            if (s[0].equals(sub)) return s[1];
        }
        return null;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0) {
            help(sender, label);
            return true;
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        String perm = perm(sub);
        if (perm == null) {
            help(sender, label);
            return true;
        }
        if (!sender.hasPermission(perm)) {
            plugin.messages().send(sender, "no-permission");
            return true;
        }
        switch (sub) {
            case "wand" -> {
                if (needPlayer(sender) instanceof Player p) {
                    p.getInventory().addItem(plugin.selections().wand());
                    plugin.messages().send(p, "wand-given");
                }
            }
            case "pos1", "pos2" -> {
                if (needPlayer(sender) instanceof Player p) plugin.selections().set(p, sub.equals("pos1"), p.getLocation().getBlock());
            }
            case "create" -> create(sender, args);
            case "delete" -> delete(sender, args);
            case "list" -> list(sender);
            case "info" -> info(sender, args);
            case "area" -> area(sender, args);
            case "resize" -> resize(sender, args);
            case "edit" -> edit(sender, args);
            case "play" -> play(sender, args);
            case "stop" -> stop(sender, args);
            case "skip" -> skip(sender);
            case "jump" -> jump(sender, args);
            case "record" -> record(sender, args);
            case "stats" -> stats(sender, args);
            case "reload" -> {
                plugin.reloadEverything();
                plugin.messages().send(sender, "reloaded", "scenes", String.valueOf(plugin.scenes().ids().size()));
            }
            default -> help(sender, label);
        }
        return true;
    }

    private void help(CommandSender sender, String label) {
        plugin.messages().send(sender, "help-header");
        for (String[] s : SUBS) {
            if (sender.hasPermission(s[1])) plugin.messages().send(sender, "help-" + s[0], "label", label);
        }
    }

    private Player needPlayer(CommandSender sender) {
        if (sender instanceof Player p) return p;
        plugin.messages().send(sender, "players-only");
        return null;
    }

    private Optional<Scenes.Entry> scene(CommandSender sender, String[] args) {
        if (args.length < 2) {
            plugin.messages().send(sender, "name-a-scene");
            return Optional.empty();
        }
        Optional<Scenes.Entry> e = plugin.scenes().get(args[1].toLowerCase(Locale.ROOT));
        if (e.isEmpty()) plugin.messages().send(sender, "no-such-scene", "scene", args[1]);
        return e;
    }

    private Optional<Selections.Box> selection(Player p) {
        Optional<Selections.Box> box = plugin.selections().get(p);
        if (box.isEmpty()) {
            plugin.messages().send(p, "no-selection");
            return Optional.empty();
        }
        if (!plugin.selections().fits(box.get())) {
            int[] s = box.get().size();
            int[] max = plugin.settings().maxSize();
            plugin.messages().send(p, "too-big", "x", String.valueOf(s[0]), "y", String.valueOf(s[1]), "z", String.valueOf(s[2]),
                    "mx", String.valueOf(max[0]), "my", String.valueOf(max[1]), "mz", String.valueOf(max[2]));
            return Optional.empty();
        }
        return box;
    }

    private void create(CommandSender sender, String[] args) {
        Player p = needPlayer(sender);
        if (p == null) return;
        if (args.length < 2 || !SceneCheck.SCENE_ID.matcher(args[1]).matches()) {
            plugin.messages().send(p, "bad-id");
            return;
        }
        String id = args[1];
        if (plugin.scenes().get(id).isPresent()) {
            plugin.messages().send(p, "scene-exists", "scene", id);
            return;
        }
        Optional<Selections.Box> box = selection(p);
        if (box.isEmpty()) return;
        try {
            plugin.scenes().save(NewScene.of(id, box.get().world(), box.get().min(), box.get().max()));
            plugin.triggers().rebuild();
            int[] s = box.get().size();
            plugin.messages().send(p, "created", "scene", id, "x", String.valueOf(s[0]), "y", String.valueOf(s[1]), "z", String.valueOf(s[2]));
        } catch (IOException e) {
            plugin.messages().send(p, "write-failed", "reason", String.valueOf(e.getMessage()));
        }
    }

    private void delete(CommandSender sender, String[] args) {
        Optional<Scenes.Entry> e = scene(sender, args);
        if (e.isEmpty()) return;
        String id = e.get().scene().id;
        for (CutsceneRun r : List.copyOf(plugin.runs().runs())) {
            if (r.scene().id.equals(id)) r.stop();
        }
        try {
            plugin.scenes().delete(id);
            plugin.triggers().rebuild();
            plugin.messages().send(sender, "deleted", "scene", id);
        } catch (IOException ex) {
            plugin.messages().send(sender, "write-failed", "reason", String.valueOf(ex.getMessage()));
        }
    }

    private void list(CommandSender sender) {
        List<String> ids = plugin.scenes().ids();
        if (ids.isEmpty()) {
            plugin.messages().send(sender, "list-empty");
            return;
        }
        plugin.messages().send(sender, "list-header", "count", String.valueOf(ids.size()));
        for (Scenes.Entry e : plugin.scenes().all()) {
            SceneWire.Scene s = e.scene();
            plugin.messages().send(sender, "list-line", "scene", s.id, "name", s.name == null ? s.id : s.name,
                    "seconds", seconds(s.length), "world", s.area.world);
        }
    }

    private static String seconds(int ticks) {
        return String.format(Locale.ROOT, "%.1f", ticks / 20.0);
    }

    private void info(CommandSender sender, String[] args) {
        Optional<Scenes.Entry> e = scene(sender, args);
        if (e.isEmpty()) return;
        SceneWire.Scene s = e.get().scene();
        int[] size = {s.area.max[0] - s.area.min[0] + 1, s.area.max[1] - s.area.min[1] + 1, s.area.max[2] - s.area.min[2] + 1};
        plugin.messages().send(sender, "info-header", "scene", s.id, "name", s.name == null ? s.id : s.name);
        plugin.messages().send(sender, "info-area", "world", s.area.world,
                "min", s.area.min[0] + " " + s.area.min[1] + " " + s.area.min[2],
                "max", s.area.max[0] + " " + s.area.max[1] + " " + s.area.max[2],
                "size", size[0] + "x" + size[1] + "x" + size[2]);
        plugin.messages().send(sender, "info-contents", "seconds", seconds(s.length),
                "actors", String.valueOf(count(s.actors)), "cameras", String.valueOf(count(s.cameras)),
                "shots", String.valueOf(count(s.shots)), "markers", markers(s));
        int triggers = s.settings == null ? 0 : count(s.settings.triggers);
        plugin.messages().send(sender, "info-settings", "skip", s.settings == null ? "none" : String.valueOf(s.settings.skip),
                "end", s.settings == null ? "return" : String.valueOf(s.settings.end), "triggers", String.valueOf(triggers));
    }

    private static int count(List<?> list) {
        return list == null ? 0 : list.size();
    }

    private static String markers(SceneWire.Scene s) {
        if (s.markers == null || s.markers.isEmpty()) return "-";
        List<String> names = new ArrayList<>();
        for (SceneWire.Marker m : s.markers) if (m != null && m.name != null) names.add(m.name);
        return String.join(", ", names);
    }

    private void area(CommandSender sender, String[] args) {
        Player p = needPlayer(sender);
        if (p == null) return;
        Optional<Scenes.Entry> e = scene(sender, args);
        if (e.isEmpty()) return;
        SceneWire.Area a = e.get().scene().area;
        if (!p.getWorld().getName().equals(a.world)) {
            plugin.messages().send(p, "other-world", "world", a.world);
            return;
        }
        Selections.Box box = new Selections.Box(a.world, a.min, a.max);
        AtomicInteger left = new AtomicInteger(20);
        Tasks.Handle[] handle = new Tasks.Handle[1];
        handle[0] = Tasks.onTimer(plugin, p, () -> {
            if (left.decrementAndGet() < 0 || !p.isOnline()) {
                handle[0].cancel();
                return;
            }
            Selections.outline(p, box, Color.fromRGB(0xffd23f));
        }, 1L, 10L);
        plugin.messages().send(p, "area-shown", "scene", e.get().scene().id);
    }

    private void resize(CommandSender sender, String[] args) {
        Player p = needPlayer(sender);
        if (p == null) return;
        Optional<Scenes.Entry> e = scene(sender, args);
        if (e.isEmpty()) return;
        Optional<Selections.Box> box = selection(p);
        if (box.isEmpty()) return;
        JsonObject json = e.get().json().deepCopy();
        JsonObject area = new JsonObject();
        area.addProperty("world", box.get().world());
        area.add("min", ints(box.get().min()));
        area.add("max", ints(box.get().max()));
        json.add("area", area);
        try {
            plugin.scenes().save(e.get().scene().id, json);
            plugin.triggers().rebuild();
            plugin.messages().send(p, "resized", "scene", e.get().scene().id);
        } catch (IOException ex) {
            plugin.messages().send(p, "write-failed", "reason", String.valueOf(ex.getMessage()));
        }
    }

    private static JsonArray ints(int[] v) {
        JsonArray a = new JsonArray();
        for (int i : v) a.add(i);
        return a;
    }

    private void edit(CommandSender sender, String[] args) {
        if (args.length >= 2 && args[1].equalsIgnoreCase("close")) {
            int n = plugin.edits().close(sender);
            if (n == 0) plugin.messages().send(sender, "edit-none-open");
            else plugin.messages().send(sender, "edit-closed", "count", n);
            return;
        }
        if (!plugin.settings().editEnabled()) {
            plugin.messages().send(sender, "edit-disabled");
            return;
        }
        Optional<Scenes.Entry> e = scene(sender, args);
        if (e.isEmpty()) return;
        plugin.edits().open(sender, e.get());
    }

    private void play(CommandSender sender, String[] args) {
        Optional<Scenes.Entry> e = scene(sender, args);
        if (e.isEmpty()) return;
        Set<Player> who = new LinkedHashSet<>();
        List<String> people = new ArrayList<>();
        Location at = null;
        for (int i = 2; i < args.length; i++) {
            if (!args[i].toLowerCase(Locale.ROOT).startsWith("at:")) {
                people.add(args[i]);
                continue;
            }
            if (!sender.hasPermission("cutscenes.play.at")) {
                plugin.messages().send(sender, "no-permission");
                return;
            }
            if (!Anchor.portable(e.get().scene())) {
                plugin.messages().send(sender, "not-portable", "scene", e.get().scene().id);
                return;
            }
            at = place(sender, args[i].substring(3), e.get().scene());
            if (at == null) return;
        }
        if (people.isEmpty()) {
            Player p = needPlayer(sender);
            if (p == null) return;
            who.add(p);
        } else {
            if (!sender.hasPermission("cutscenes.play.others")) {
                plugin.messages().send(sender, "no-permission");
                return;
            }
            for (String arg : people) {
                for (String part : arg.split(",")) {
                    if (part.isBlank()) continue;
                    if (part.equalsIgnoreCase("@a")) {
                        who.addAll(Bukkit.getOnlinePlayers());
                    } else if (part.toLowerCase(Locale.ROOT).startsWith("radius:")) {
                        if (!(sender instanceof Player p)) {
                            plugin.messages().send(sender, "players-only");
                            return;
                        }
                        double r;
                        try {
                            r = finite(part.substring("radius:".length()));
                        } catch (NumberFormatException ex) {
                            plugin.messages().send(sender, "bad-radius", "value", part);
                            return;
                        }
                        for (Player o : p.getWorld().getPlayers()) {
                            if (o.getLocation().distanceSquared(p.getLocation()) <= r * r) who.add(o);
                        }
                    } else {
                        Player o = Bukkit.getPlayerExact(part);
                        if (o == null) {
                            plugin.messages().send(sender, "no-such-player", "player", part);
                            return;
                        }
                        who.add(o);
                    }
                }
            }
        }
        if (who.isEmpty()) {
            plugin.messages().send(sender, "nobody-to-play-for");
            return;
        }
        String id = e.get().scene().id;
        boolean played = at == null ? plugin.runs().play(id, who).isPresent() : plugin.runs().play(id, who, at).isPresent();
        if (played) {
            if (!(who.size() == 1 && who.contains(sender))) {
                plugin.messages().send(sender, "playing", "scene", id, "count", String.valueOf(who.size()));
            }
        } else {
            plugin.messages().send(sender, "play-failed", "scene", id);
        }
    }

    /**
     * Where {@code at:} puts a portable scene: {@code here} (where the sender
     * stands, facing their way), a player's name (where they stand), or
     * {@code x,y,z[,yaw]} in the sender's world (the scene's own, from the console).
     */
    private Location place(CommandSender sender, String spec, SceneWire.Scene scene) {
        if (spec.equalsIgnoreCase("here")) {
            Player p = needPlayer(sender);
            return p == null ? null : p.getLocation();
        }
        String[] parts = spec.split(",");
        if (parts.length >= 3) {
            try {
                double x = finite(parts[0]);
                double y = finite(parts[1]);
                double z = finite(parts[2]);
                float yaw = parts.length >= 4 ? (float) finite(parts[3]) : 0f;
                World w = sender instanceof Player p ? p.getWorld() : Bukkit.getWorld(scene.area.world);
                if (w == null) {
                    plugin.messages().send(sender, "no-world", "world", scene.area.world);
                    return null;
                }
                return new Location(w, x, y, z, yaw, 0);
            } catch (NumberFormatException ex) {
                plugin.messages().send(sender, "bad-place", "value", spec);
                return null;
            }
        }
        Player o = Bukkit.getPlayerExact(spec);
        if (o == null) {
            plugin.messages().send(sender, "bad-place", "value", spec);
            return null;
        }
        return o.getLocation();
    }

    private void stop(CommandSender sender, String[] args) {
        if (args.length >= 2) {
            if (!sender.hasPermission("cutscenes.stop.others")) {
                plugin.messages().send(sender, "no-permission");
                return;
            }
            if (args[1].equalsIgnoreCase("all")) {
                int n = plugin.runs().runs().size();
                plugin.runs().stopAll();
                plugin.messages().send(sender, "stopped-all", "count", String.valueOf(n));
                return;
            }
            Player o = Bukkit.getPlayerExact(args[1]);
            if (o == null) {
                plugin.messages().send(sender, "no-such-player", "player", args[1]);
                return;
            }
            plugin.messages().send(sender, plugin.runs().stop(o) ? "stopped-other" : "not-watching-other", "player", o.getName());
            return;
        }
        Player p = needPlayer(sender);
        if (p == null) return;
        if (!plugin.runs().stop(p)) plugin.messages().send(p, "not-watching");
    }

    private void skip(CommandSender sender) {
        Player p = needPlayer(sender);
        if (p == null) return;
        Optional<CutsceneRun> run = plugin.runs().runOf(p);
        if (run.isEmpty()) {
            plugin.messages().send(p, "not-watching");
            return;
        }
        SceneWire.Settings s = run.get().scene().settings;
        if (s == null || !"sneak".equals(s.skip)) {
            // Staff may still leave a scene that cannot be skipped.
            if (p.hasPermission("cutscenes.stop")) plugin.runs().stop(p);
            else plugin.messages().send(p, "cannot-skip");
            return;
        }
        boolean vote = "majority".equals(s.skipMode) && run.get().viewers().size() > 1;
        plugin.runs().skip(p);
        if (vote && plugin.runs().runOf(p).isPresent()) plugin.messages().send(p, "skip-voted");
    }

    // ------------------------------------------------------------------ record

    /**
     * {@code /cutscene record <scene> <actor|camera:<id>> [from:<s>] [for:<s>]},
     * {@code /cutscene record stop} (keep the take), {@code /cutscene record cancel}.
     */
    private void record(CommandSender sender, String[] args) {
        Player p = needPlayer(sender);
        if (p == null) return;
        if (args.length >= 2 && args[1].equalsIgnoreCase("stop")) {
            if (!plugin.recorder().finish(p)) plugin.messages().send(p, "record-none");
            return;
        }
        if (args.length >= 2 && args[1].equalsIgnoreCase("cancel")) {
            plugin.messages().send(p, plugin.recorder().stopQuietly(p) ? "record-cancelled" : "record-none");
            return;
        }
        Optional<Scenes.Entry> e = scene(sender, args);
        if (e.isEmpty()) return;
        SceneWire.Scene scene = e.get().scene();
        if (args.length < 3) {
            plugin.messages().send(p, "record-usage");
            return;
        }
        String what = args[2];
        boolean camera = what.toLowerCase(Locale.ROOT).startsWith("camera:");
        String id = camera ? what.substring("camera:".length()) : what;
        if (!id.matches("[A-Za-z0-9_.-]{1,48}")) {
            plugin.messages().send(p, "record-bad-id", "value", what);
            return;
        }
        if (!p.getWorld().getName().equals(scene.area.world)) {
            plugin.messages().send(p, "other-world", "world", scene.area.world);
            return;
        }
        if (plugin.edits().openFor(scene.id)) {
            plugin.messages().send(p, "record-editor-open", "scene", scene.id);
            return;
        }
        double from = 0;
        double length = 30;
        for (int i = 3; i < args.length; i++) {
            String a = args[i].toLowerCase(Locale.ROOT);
            try {
                if (a.startsWith("from:")) from = finite(a.substring(5));
                else if (a.startsWith("for:")) length = finite(a.substring(4));
            } catch (NumberFormatException ex) {
                plugin.messages().send(p, "record-usage");
                return;
            }
        }
        boolean exists = camera
                ? scene.cameras != null && scene.cameras.stream().anyMatch(c -> c != null && id.equals(c.id))
                : scene.actors != null && scene.actors.stream().anyMatch(a -> a != null && id.equals(a.id));
        boolean taken = !exists && (camera
                ? scene.actors != null && scene.actors.stream().anyMatch(a -> a != null && id.equals(a.id))
                : scene.cameras != null && scene.cameras.stream().anyMatch(c -> c != null && id.equals(c.id)));
        if (taken) {
            plugin.messages().send(p, "record-bad-id", "value", what);
            return;
        }
        Location l = p.getLocation();
        int[] min = scene.area.min;
        int[] max = scene.area.max;
        boolean inside = l.getX() >= min[0] && l.getX() <= max[0] + 1 && l.getY() >= min[1] && l.getY() <= max[1] + 1
                && l.getZ() >= min[2] && l.getZ() <= max[2] + 1;
        if (!inside) plugin.messages().send(p, "record-outside", "scene", scene.id);
        plugin.recorder().start(p, e.get(), new ai.resourcepack.addons.cutscenes.record.Recorder.Target(
                camera ? null : id, camera ? id : null, !exists), (int) Math.round(from * 20), (int) Math.round(length * 20));
    }

    // ------------------------------------------------------------------ stats

    /** {@code /cutscene stats <scene> [reset]}. */
    private void stats(CommandSender sender, String[] args) {
        Optional<Scenes.Entry> e = scene(sender, args);
        if (e.isEmpty()) return;
        String id = e.get().scene().id;
        if (args.length >= 3 && args[2].equalsIgnoreCase("reset")) {
            if (!sender.hasPermission("cutscenes.stats.reset")) {
                plugin.messages().send(sender, "no-permission");
                return;
            }
            plugin.stats().reset(id);
            plugin.messages().send(sender, "stats-reset", "scene", id);
            return;
        }
        Stats.Counts c = plugin.stats().of(id);
        if (c.plays == 0) {
            plugin.messages().send(sender, "stats-none", "scene", id);
            return;
        }
        plugin.messages().send(sender, "stats-header", "scene", id, "plays", String.valueOf(c.plays),
                "since", c.since == null ? "-" : c.since.substring(0, Math.min(10, c.since.length())));
        plugin.messages().send(sender, "stats-line", "finished", pct(c.finished, c.plays), "skipped", pct(c.skipped, c.plays),
                "stopped", String.valueOf(c.stopped), "quit", String.valueOf(c.quit));
        List<int[]> busiest = new ArrayList<>();
        for (int i = 0; i < c.skipSeconds.size(); i++) if (c.skipSeconds.get(i) > 0) busiest.add(new int[]{i, c.skipSeconds.get(i)});
        busiest.sort((a, b) -> Integer.compare(b[1], a[1]));
        if (!busiest.isEmpty()) {
            List<String> parts = new ArrayList<>();
            for (int[] b : busiest.subList(0, Math.min(3, busiest.size()))) parts.add(b[0] + "s (" + b[1] + ")");
            plugin.messages().send(sender, "stats-skips", "seconds", String.join(", ", parts));
        }
    }

    private static String pct(int n, int of) {
        return of <= 0 ? "0%" : Math.round(n * 100.0 / of) + "% (" + n + ")";
    }

    private void jump(CommandSender sender, String[] args) {
        Player p = needPlayer(sender);
        if (p == null) return;
        if (args.length < 2) {
            plugin.messages().send(p, "name-a-marker");
            return;
        }
        Optional<CutsceneRun> run = plugin.runs().runOf(p);
        if (run.isEmpty()) {
            plugin.messages().send(p, "not-watching");
            return;
        }
        // Only where one of the scene's dialogs offered it (RunManager.takeOffer),
        // unless this player may move any scene they watch.
        if (!p.hasPermission("cutscenes.jump.any") && !plugin.runs().takeOffer(p, args[1])) {
            plugin.messages().send(p, "jump-not-offered");
            return;
        }
        if (!run.get().jump(args[1])) plugin.messages().send(p, "no-such-marker", "marker", args[1]);
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        if (args.length == 1) {
            for (String[] s : SUBS) if (sender.hasPermission(s[1])) out.add(s[0]);
            return filter(out, args[0]);
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        String perm = perm(sub);
        if (perm == null || !sender.hasPermission(perm)) return out;
        if (args.length == 2) {
            switch (sub) {
                case "delete", "info", "area", "resize", "play", "stats" -> out.addAll(plugin.scenes().ids());
                case "record" -> {
                    out.addAll(plugin.scenes().ids());
                    out.add("stop");
                    out.add("cancel");
                }
                case "edit" -> {
                    out.addAll(plugin.scenes().ids());
                    out.add("close");
                }
                case "create" -> out.add("<id>");
                case "stop" -> {
                    if (sender.hasPermission("cutscenes.stop.others")) {
                        out.add("all");
                        for (Player p : Bukkit.getOnlinePlayers()) out.add(p.getName());
                    }
                }
                case "jump" -> {
                    if (sender instanceof Player p) {
                        plugin.runs().runOf(p).ifPresent(r -> {
                            if (r.scene().markers != null) {
                                for (SceneWire.Marker m : r.scene().markers) if (m != null && m.name != null) out.add(m.name);
                            }
                        });
                    }
                }
                default -> {
                }
            }
            return filter(out, args[1]);
        }
        if (sub.equals("play")) {
            if (sender.hasPermission("cutscenes.play.others")) {
                out.add("@a");
                out.add("radius:");
                for (Player p : Bukkit.getOnlinePlayers()) out.add(p.getName());
            }
            if (sender.hasPermission("cutscenes.play.at")) {
                out.add("at:here");
                out.add("at:");
            }
            return filter(out, args[args.length - 1]);
        }
        if (sub.equals("record")) {
            if (args.length == 3) {
                plugin.scenes().get(args[1].toLowerCase(Locale.ROOT)).ifPresent(entry -> {
                    SceneWire.Scene s = entry.scene();
                    if (s.actors != null) for (SceneWire.Actor a : s.actors) if (a != null && a.id != null) out.add(a.id);
                    if (s.cameras != null) for (SceneWire.Camera c : s.cameras) if (c != null && c.id != null) out.add("camera:" + c.id);
                });
                out.add(Messages.line("new-actor"));
            } else {
                out.add("from:");
                out.add("for:");
            }
            return filter(out, args[args.length - 1]);
        }
        if (sub.equals("stats") && args.length == 3 && sender.hasPermission("cutscenes.stats.reset")) {
            out.add("reset");
            return filter(out, args[2]);
        }
        return out;
    }

    private static List<String> filter(List<String> options, String typed) {
        String t = typed.toLowerCase(Locale.ROOT);
        List<String> out = new ArrayList<>();
        for (String o : options) if (o.toLowerCase(Locale.ROOT).startsWith(t)) out.add(o);
        return out;
    }

    /** A number somebody typed. "NaN" and "Infinity" parse, and are nowhere a thing can be put. */
    private static double finite(String text) {
        double value = Double.parseDouble(text.trim());
        if (!Double.isFinite(value)) {
            throw new NumberFormatException(text);
        }
        return value;
    }
}
