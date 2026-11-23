package ai.resourcepack.addons.cutscenes.command;

import ai.resourcepack.addons.cutscenes.CutscenesPlugin;
import ai.resourcepack.addons.cutscenes.api.CutsceneRun;
import ai.resourcepack.addons.cutscenes.area.Selections;
import ai.resourcepack.addons.cutscenes.scene.NewScene;
import ai.resourcepack.addons.cutscenes.scene.SceneCheck;
import ai.resourcepack.addons.cutscenes.scene.Scenes;
import ai.resourcepack.addons.cutscenes.wire.SceneWire;
import ai.resourcepack.common.scheduler.Tasks;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import org.bukkit.Bukkit;
import org.bukkit.Color;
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
            {"skip", "cutscenes.skip"}, {"jump", "cutscenes.jump"}, {"reload", "cutscenes.reload"},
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
            plugin.messages().send(sender, n == 0 ? "edit-none-open" : "edit-closed", "count", String.valueOf(n));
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
        if (args.length < 3) {
            Player p = needPlayer(sender);
            if (p == null) return;
            who.add(p);
        } else {
            if (!sender.hasPermission("cutscenes.play.others")) {
                plugin.messages().send(sender, "no-permission");
                return;
            }
            for (int i = 2; i < args.length; i++) {
                for (String part : args[i].split(",")) {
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
                            r = Double.parseDouble(part.substring("radius:".length()));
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
        if (plugin.runs().play(id, who).isPresent()) {
            if (!(who.size() == 1 && who.contains(sender))) {
                plugin.messages().send(sender, "playing", "scene", id, "count", String.valueOf(who.size()));
            }
        } else {
            plugin.messages().send(sender, "play-failed", "scene", id);
        }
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
        if (s != null && "none".equals(s.skip) && !p.hasPermission("cutscenes.stop")) {
            plugin.messages().send(p, "cannot-skip");
            return;
        }
        plugin.runs().skip(p);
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
                case "delete", "info", "area", "resize", "play" -> out.addAll(plugin.scenes().ids());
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
        if (sub.equals("play") && sender.hasPermission("cutscenes.play.others")) {
            out.add("@a");
            out.add("radius:");
            for (Player p : Bukkit.getOnlinePlayers()) out.add(p.getName());
            return filter(out, args[args.length - 1]);
        }
        return out;
    }

    private static List<String> filter(List<String> options, String typed) {
        String t = typed.toLowerCase(Locale.ROOT);
        List<String> out = new ArrayList<>();
        for (String o : options) if (o.toLowerCase(Locale.ROOT).startsWith(t)) out.add(o);
        return out;
    }
}
