package ai.resourcepack.addons.cutscenes.record;

import ai.resourcepack.addons.cutscenes.text.Messages;
import ai.resourcepack.addons.cutscenes.CutscenesPlugin;
import ai.resourcepack.addons.cutscenes.scene.Scenes;
import ai.resourcepack.addons.cutscenes.text.Text;
import ai.resourcepack.addons.cutscenes.wire.SceneWire;
import ai.resourcepack.common.scheduler.Tasks;
import ai.resourcepack.engine.api.ContentId;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerAnimationEvent;
import org.bukkit.event.player.PlayerAnimationType;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * {@code /cutscene record}: act a part out in game and keep it. While a take
 * runs, the player's position and facing are sampled every tick, and so are
 * their sneaking, their arm swings and what they hold. When it stops, the path
 * is thinned to the keys that matter and written into the scene: an actor's
 * path (and its sneaks, swings and held items as clips), or a camera's path
 * from the player's eyes. What the take covered replaces what was there in
 * that stretch of time; everything else in the scene is left as it was.
 *
 * <p>Positions are kept relative to the scene's area, like every position in
 * it, so a take is acted where the scene is.
 */
public final class Recorder implements Listener {
    /** Ticks before a take starts, counted down on screen. */
    private static final int COUNTDOWN = 60;
    /** A scene's longest, matching the editor's checks and SceneCheck. */
    private static final int MAX_TICKS = 20 * 60 * 10;

    /** What a take is recorded into. */
    public record Target(String actor, String camera, boolean create) {
    }

    private static final class Take {
        final Player player;
        final String scene;
        final Target target;
        final int from;
        final int limit;
        final List<Takes.Sample> samples = new ArrayList<>();
        final List<Integer> swings = new ArrayList<>();
        int age = -COUNTDOWN;
        Tasks.Handle timer;

        Take(Player player, String scene, Target target, int from, int limit) {
            this.player = player;
            this.scene = scene;
            this.target = target;
            this.from = from;
            this.limit = limit;
        }
    }

    private final CutscenesPlugin plugin;
    private final Map<UUID, Take> takes = new ConcurrentHashMap<>();

    public Recorder(CutscenesPlugin plugin) {
        this.plugin = plugin;
    }

    public boolean recording(Player p) {
        return takes.containsKey(p.getUniqueId());
    }

    /** Starts a take after a countdown. {@code from} is the scene tick it starts at; {@code limit} the most ticks it runs. */
    public void start(Player p, Scenes.Entry entry, Target target, int from, int limit) {
        stopQuietly(p);
        Take take = new Take(p, entry.scene().id, target, Math.max(0, from), Math.max(20, Math.min(MAX_TICKS, limit)));
        takes.put(p.getUniqueId(), take);
        take.timer = Tasks.onTimer(plugin, p, () -> tick(take), 1L, 1L);
        plugin.messages().send(p, "record-ready", "scene", take.scene, "seconds", String.valueOf(take.limit / 20));
    }

    private void tick(Take take) {
        Player p = take.player;
        if (!p.isOnline() || takes.get(p.getUniqueId()) != take) {
            if (take.timer != null) take.timer.cancel();
            return;
        }
        if (take.age < 0) {
            if (take.age % 20 == 0) {
                p.sendTitle("§e" + (-take.age / 20), Text.legacy(plugin.messages().component("record-countdown")), 0, 25, 0);
            }
            take.age++;
            if (take.age == 0) p.sendTitle("§c●", Text.legacy(plugin.messages().component("record-rolling")), 0, 15, 10);
            return;
        }
        Location l = take.target.camera() != null ? p.getEyeLocation() : p.getLocation();
        take.samples.add(new Takes.Sample(take.from + take.age, l.getX(), l.getY(), l.getZ(), l.getYaw(), l.getPitch(), p.isSneaking(), held(p)));
        if (take.age % 20 == 0) {
            Text.actionBar(p, plugin.messages().component("record-rec",
                    "seconds", String.valueOf(take.age / 20), "limit", String.valueOf(take.limit / 20)));
        }
        take.age++;
        if (take.age >= take.limit || take.from + take.age >= MAX_TICKS) finish(p);
    }

    private String held(Player p) {
        ItemStack stack = p.getInventory().getItemInMainHand();
        if (stack == null || stack.getType().isAir()) return null;
        Optional<ContentId> id = plugin.engine().items().idOf(stack);
        return id.map(ContentId::toString).orElse(stack.getType().getKey().toString());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSwing(PlayerAnimationEvent event) {
        if (event.getAnimationType() != PlayerAnimationType.ARM_SWING) return;
        Take take = takes.get(event.getPlayer().getUniqueId());
        if (take != null && take.age >= 0) take.swings.add(take.from + take.age);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        stopQuietly(event.getPlayer());
    }

    /** Ends a take and writes it. False when they were not recording. */
    public boolean finish(Player p) {
        Take take = takes.remove(p.getUniqueId());
        if (take == null) return false;
        if (take.timer != null) take.timer.cancel();
        if (take.samples.size() < 2) {
            plugin.messages().send(p, "record-too-short");
            return true;
        }
        Optional<Scenes.Entry> entry = plugin.scenes().get(take.scene);
        if (entry.isEmpty()) {
            plugin.messages().send(p, "no-such-scene", "scene", take.scene);
            return true;
        }
        SceneWire.Scene scene = Scenes.GSON.fromJson(entry.get().json(), SceneWire.Scene.class);
        String into;
        try {
            into = write(scene, take);
        } catch (IllegalStateException e) {
            plugin.messages().send(p, "record-failed", "reason", e.getMessage());
            return true;
        }
        try {
            Scenes.Entry saved = plugin.scenes().save(scene);
            plugin.skins().prepare(saved.scene());
            plugin.triggers().rebuild();
        } catch (IOException e) {
            plugin.messages().send(p, "write-failed", "reason", String.valueOf(e.getMessage()));
            return true;
        }
        int end = take.samples.get(take.samples.size() - 1).t();
        plugin.messages().send(p, "record-saved", "scene", take.scene, "into", into,
                "from", String.format(java.util.Locale.ROOT, "%.1f", take.from / 20.0),
                "to", String.format(java.util.Locale.ROOT, "%.1f", end / 20.0));
        return true;
    }

    /** Drops a take unwritten. */
    public boolean stopQuietly(Player p) {
        Take take = takes.remove(p.getUniqueId());
        if (take == null) return false;
        if (take.timer != null) take.timer.cancel();
        return true;
    }

    public void shutdown() {
        for (Take t : List.copyOf(takes.values())) {
            if (t.timer != null) t.timer.cancel();
        }
        takes.clear();
    }

    // ------------------------------------------------------------------ writing a take

    /** Puts the take into the scene object; answers what it went into. */
    String write(SceneWire.Scene scene, Take take) {
        int[] o = scene.area.min;
        List<SceneWire.Key> keys = Takes.thin(take.samples, o);
        int start = take.samples.get(0).t();
        int end = take.samples.get(take.samples.size() - 1).t();
        if (end >= scene.length) scene.length = Math.min(MAX_TICKS, end + 20);

        if (take.target.camera() != null) {
            SceneWire.Camera cam = camera(scene, take.target.camera());
            if (cam == null) {
                if (!take.target.create()) throw new IllegalStateException(Messages.line("no-such-camera", "camera", take.target.camera()));
                cam = new SceneWire.Camera();
                cam.id = take.target.camera();
                cam.name = Messages.line("recorded-camera");
                cam.path = new ArrayList<>();
                if (scene.cameras == null) scene.cameras = new ArrayList<>();
                scene.cameras.add(cam);
            }
            cam.smooth = false;
            cam.path = Takes.splice(cam.path, keys, start, end);
            return Messages.line("into-camera", "camera", cam.id);
        }

        SceneWire.Actor actor = actor(scene, take.target.actor());
        if (actor == null) {
            if (!take.target.create()) throw new IllegalStateException(Messages.line("no-such-actor", "actor", take.target.actor()));
            actor = new SceneWire.Actor();
            actor.id = take.target.actor();
            actor.name = take.player.getName();
            actor.kind = "npc";
            actor.skin = new SceneWire.Skin();
            actor.skin.player = take.player.getName();
            actor.audience = "viewers";
            actor.path = new ArrayList<>();
            actor.clips = new ArrayList<>();
            actor.strideMatch = true;
            if (scene.actors == null) scene.actors = new ArrayList<>();
            scene.actors.add(actor);
        }
        actor.smooth = false;
        actor.facePath = false;
        actor.path = Takes.splice(actor.path, keys, start, end);
        if (actor.clips == null) actor.clips = new ArrayList<>();
        boolean figure = "npc".equals(actor.kind) || "viewer".equals(actor.kind);
        // What the take covered replaces the clips it acted out in that stretch.
        for (Iterator<SceneWire.Clip> it = actor.clips.iterator(); it.hasNext(); ) {
            SceneWire.Clip c = it.next();
            if (c == null || c.t < start || c.t > end) continue;
            boolean ours = "hold".equals(c.kind) || "swing".equals(c.kind)
                    || ("emote".equals(c.kind) && ("cutscenes_sneak".equals(c.id) || "cutscenes_attack".equals(c.id)));
            if (ours) it.remove();
        }
        // Sneaks: the sneak emote for as long as they crouched.
        int sneakFrom = -1;
        for (Takes.Sample s : take.samples) {
            if (s.sneaking() && sneakFrom < 0) sneakFrom = s.t();
            if (!s.sneaking() && sneakFrom >= 0) {
                if (figure) actor.clips.add(sneak(sneakFrom, s.t() - sneakFrom));
                sneakFrom = -1;
            }
        }
        if (sneakFrom >= 0 && figure) actor.clips.add(sneak(sneakFrom, end - sneakFrom + 1));
        // Swings, at most one every 6 ticks.
        int lastSwing = -100;
        for (int t : take.swings) {
            if (t - lastSwing < 6) continue;
            lastSwing = t;
            SceneWire.Clip c = new SceneWire.Clip();
            c.t = t;
            if (figure) {
                c.kind = "emote";
                c.id = "cutscenes_attack";
                c.blend = 2;
            } else {
                c.kind = "swing";
            }
            actor.clips.add(c);
        }
        // What they held, each time it changed.
        String was = "\u0000";
        for (Takes.Sample s : take.samples) {
            String now = s.held() == null ? "" : s.held();
            if (!now.equals(was)) {
                SceneWire.Clip c = new SceneWire.Clip();
                c.t = s.t();
                c.kind = "hold";
                c.hand = "main";
                c.id = now.isEmpty() ? null : now;
                actor.clips.add(c);
                was = now;
            }
        }
        actor.clips.sort((a, b) -> Integer.compare(a.t, b.t));
        // A figure's head pitch follows the take's.
        if (figure) {
            if (actor.look == null) actor.look = new ArrayList<>();
            actor.look.removeIf(l -> l != null && l.t >= start && l.t <= end);
            float lastPitch = Float.NaN;
            for (Takes.Sample s : take.samples) {
                if (!Float.isNaN(lastPitch) && Math.abs(s.pitch() - lastPitch) < 6 && s.t() != end) continue;
                SceneWire.Look l = new SceneWire.Look();
                l.t = s.t();
                l.yaw = 0f;
                l.pitch = Math.max(-60f, Math.min(60f, s.pitch()));
                actor.look.add(l);
                lastPitch = s.pitch();
            }
            SceneWire.Look back = new SceneWire.Look();
            back.t = Math.min(scene.length - 1, end + 1);
            actor.look.add(back);
            actor.look.sort((a, b) -> Integer.compare(a.t, b.t));
        }
        return Messages.line("into-actor", "actor", actor.id);
    }

    private static SceneWire.Clip sneak(int t, int length) {
        SceneWire.Clip c = new SceneWire.Clip();
        c.t = t;
        c.kind = "emote";
        c.id = "cutscenes_sneak";
        c.loop = true;
        c.length = Math.max(1, length);
        c.blend = 3;
        return c;
    }

    private static SceneWire.Actor actor(SceneWire.Scene s, String id) {
        if (s.actors == null) return null;
        for (SceneWire.Actor a : s.actors) {
            if (a != null && id.equals(a.id)) return a;
        }
        return null;
    }

    private static SceneWire.Camera camera(SceneWire.Scene s, String id) {
        if (s.cameras == null) return null;
        for (SceneWire.Camera c : s.cameras) {
            if (c != null && id.equals(c.id)) return c;
        }
        return null;
    }
}
