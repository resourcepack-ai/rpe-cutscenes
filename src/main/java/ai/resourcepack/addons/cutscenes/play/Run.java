package ai.resourcepack.addons.cutscenes.play;

import ai.resourcepack.addons.cutscenes.CutscenesPlugin;
import ai.resourcepack.addons.cutscenes.api.CutsceneEndEvent;
import ai.resourcepack.addons.cutscenes.api.CutsceneEvent;
import ai.resourcepack.addons.cutscenes.api.CutsceneMarkerEvent;
import ai.resourcepack.addons.cutscenes.api.CutsceneRun;
import ai.resourcepack.addons.cutscenes.text.Placeholders;
import ai.resourcepack.addons.cutscenes.wire.SceneWire;
import ai.resourcepack.addons.cutscenes.wire.SceneWire.Actor;
import ai.resourcepack.addons.cutscenes.wire.SceneWire.Camera;
import ai.resourcepack.addons.cutscenes.wire.SceneWire.Clip;
import ai.resourcepack.addons.cutscenes.wire.SceneWire.Marker;
import ai.resourcepack.addons.cutscenes.wire.SceneWire.SceneEvent;
import ai.resourcepack.addons.cutscenes.wire.SceneWire.ScreenItem;
import ai.resourcepack.common.scheduler.Tasks;
import ai.resourcepack.engine.RPEnginePlugin;
import ai.resourcepack.engine.api.ContentId;
import ai.resourcepack.engine.api.EmoteInfo;
import ai.resourcepack.engine.api.SoundInfo;
import ai.resourcepack.engine.api.VehicleInfo;
import ai.resourcepack.engine.api.VehicleSeat;
import ai.resourcepack.engine.api.VfxOptions;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Registry;
import org.bukkit.SoundCategory;
import org.bukkit.WeatherType;
import org.bukkit.World;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Openable;
import org.bukkit.block.data.type.Door;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * One scene playing for a group of viewers.
 *
 * <p><b>The camera.</b> Every camera of the scene is an invisible item display
 * of its own, shown only to the viewers, moved every tick to where
 * {@link Sampler#cameraPose} puts it with a two-tick glide, so the client
 * interpolates between moves. The viewers are spectators spectating the live
 * camera's display. A cut is {@code setSpectatorTarget} onto another camera's
 * display, which is already where it should be: a clean cut, with no frame of
 * one camera gliding across the scene to where the next shot starts, which is
 * what re-teleporting a single display would risk (the client may receive the
 * zero-length glide and the move in either order).
 *
 * <p><b>The clock</b> is ticks from the start, advanced once a game tick on
 * the thread owning the area's middle ({@link Tasks#atTimer}). Everything
 * continuous (where an actor or a camera is, what a figure is playing) is
 * worked out from the tick alone, so a seek or a marker jump lands right.
 * Everything that happens at a moment (a sound, a command, a title) fires as
 * the clock passes it and is skipped by a jump.
 */
public final class Run implements CutsceneRun, Cast.Context {
    private final CutscenesPlugin plugin;
    private final RPEnginePlugin engine;
    private final RunManager manager;
    private final SceneWire.Scene scene;
    private final World world;
    /** Where the scene's positions land: its own area, or (portable) wherever it was played. */
    private final Anchor anchor;
    /** The place a portable scene was played at; null at home. A chained portable scene plays here too. */
    private final Location playedAt;
    private final boolean preview;
    /** Console commands a preview may run (the saved scene's); null for a saved scene, which runs all of its own. */
    private final Set<String> allowedCommands;
    private final List<Player> viewers = new ArrayList<>();
    private final Map<UUID, Stranded.State> saved = new HashMap<>();
    private final Map<UUID, Integer> sneak = new HashMap<>();
    private final Map<UUID, Integer> joinedAt = new HashMap<>();
    private final Map<String, ItemDisplay> cameras = new LinkedHashMap<>();
    private final Map<String, Cast.Member> members = new LinkedHashMap<>();
    private final Map<String, ActorClock.Length> lengthCache = new HashMap<>();
    private final List<Location> blocks = new ArrayList<>();
    /** What the viewers are shown at a block that an event changed, so a door toggles from what they see. */
    private final Map<Location, BlockData> shown = new HashMap<>();
    private final Debris debris = new Debris();
    /** Viewers who asked to skip with /cutscene skip, under skipMode majority. */
    private final Set<UUID> votes = new HashSet<>();
    private int lastVoteCount;
    private final List<int[]> particleBursts = new ArrayList<>();
    private final List<SceneEvent> timedParticles = new ArrayList<>();
    private final List<ScreenItem> screenItems;
    private final Screen screen;
    private final ActorClock.Lengths lengths;
    private Tasks.Handle timer;
    private int tick = -1;
    private int processed = -1;
    private Integer seekTo;
    private boolean paused;
    private long pausedAt;
    private boolean ended;
    private boolean timeChanged;
    private boolean weatherChanged;
    private boolean musicStarted;
    private boolean dialogShown;
    private Camera live;
    private Sampler.Pose livePose;
    /** Set while this run moves a spectator itself, so the listener lets the change through. */
    boolean switching;

    Run(CutscenesPlugin plugin, RunManager manager, SceneWire.Scene scene, World world, Location playedAt,
        boolean preview, Set<String> allowedCommands) {
        this.plugin = plugin;
        this.engine = plugin.engine();
        this.manager = manager;
        this.scene = scene;
        this.world = world;
        this.playedAt = playedAt == null ? null : playedAt.clone();
        this.anchor = playedAt == null ? Anchor.home(scene.area.min)
                : Anchor.at(scene.settings, playedAt.getX(), playedAt.getY(), playedAt.getZ(), playedAt.getYaw());
        this.preview = preview;
        this.allowedCommands = allowedCommands;
        this.screenItems = Sampler.ordered(scene.screen, s -> s.t);
        this.screen = new Screen(this);
        Map<String, EmoteFiles.Emote> own = manager.ownEmotes();
        this.lengths = new ActorClock.Lengths() {
            @Override
            public ActorClock.Length emote(String id) {
                return lengthCache.computeIfAbsent(id, k -> {
                    EmoteFiles.Emote e = own.get(k);
                    if (e != null) return new ActorClock.Length(e.length(), e.loop());
                    Optional<EmoteInfo> info = engine.emotes().info(k);
                    return info.map(i -> new ActorClock.Length(i.length(), i.loop())).orElse(null);
                });
            }
        };
    }

    // ------------------------------------------------------------------ starting

    /** Stands the scene up and takes the viewers in. False when nobody could be taken (nothing has changed then). */
    boolean start(List<Player> who) {
        for (Player p : who) {
            try {
                saved.put(p.getUniqueId(), plugin.stranded().save(p, scene.id));
                viewers.add(p);
            } catch (IOException e) {
                plugin.getLogger().warning("Could not save " + p.getName() + "'s state, so they are not taken into "
                        + scene.id + ": " + e.getMessage());
                plugin.messages().send(p, "play-state-failed");
            }
        }
        if (viewers.isEmpty()) return false;

        if (scene.actors != null) {
            for (Actor a : scene.actors) {
                Cast.Member m = a == null ? null : Cast.of(this, a);
                if (m != null) members.put(a.id, m);
            }
        }
        if (scene.cameras != null) {
            for (Camera c : scene.cameras) {
                if (c == null || c.id == null) continue;
                Sampler.Pose pose = Sampler.cameraPose(scene, c, 0);
                cameras.put(c.id, Stage.display(plugin, pose == null ? centre() : at(pose), viewers));
            }
        }
        if (cameras.isEmpty()) {
            plugin.getLogger().warning("Scene " + scene.id + " has no camera; its viewers watch from the middle of the area.");
            cameras.put("", Stage.display(plugin, centre(), viewers));
        }
        live = Sampler.liveCamera(scene, 0);
        livePose = Sampler.livePose(scene, 0);
        Location startAt = livePose == null ? centre() : at(livePose);

        for (Player p : viewers) {
            p.closeInventory();
            hideAround(p);
            switching = true;
            try {
                if (p.getSpectatorTarget() != null) p.setSpectatorTarget(null);
                Stage.move(p, startAt);
                p.setGameMode(GameMode.SPECTATOR);
            } finally {
                switching = false;
            }
            joinedAt.put(p.getUniqueId(), 0);
            if (!preview) plugin.stats().started(scene.id);
            if (scene.settings != null && "sneak".equals(scene.settings.skip)) {
                plugin.messages().send(p, viewers.size() > 1 && "majority".equals(scene.settings.skipMode) ? "skip-hint-vote" : "skip-hint");
            }
            if (preview) plugin.messages().send(p, "preview-start", "scene", scene.id);
        }
        if (scene.settings != null && scene.settings.freezeTime && scene.settings.time != null) {
            for (Player p : viewers) p.setPlayerTime(scene.settings.time, false);
            timeChanged = true;
        }
        timer = Tasks.atTimer(plugin, centre(), this::step, 1L, 1L);
        return true;
    }

    /** Hides a viewer from everybody outside the run, and (hideOthers) everybody else from them. */
    void hideAround(Player p) {
        boolean others = scene.settings == null || scene.settings.hideOthers;
        for (Player o : Bukkit.getOnlinePlayers()) {
            if (o.equals(p)) continue;
            if (!viewers.contains(o)) o.hidePlayer(plugin, p);
            if (others || viewers.contains(o)) p.hidePlayer(plugin, o);
        }
    }

    /** Somebody joined the server mid-run: they do not see the viewers, and (hideOthers) the viewers do not see them. */
    void hideFromNewcomer(Player o) {
        boolean others = scene.settings == null || scene.settings.hideOthers;
        for (Player p : viewers) {
            o.hidePlayer(plugin, p);
            if (others) p.hidePlayer(plugin, o);
        }
    }

    private Location centre() {
        int[] min = scene.area.min;
        int[] max = scene.area.max;
        return at(new double[]{(max[0] - min[0] + 1) / 2.0, (max[1] - min[1] + 1) / 2.0, (max[2] - min[2] + 1) / 2.0}, 0, 0);
    }

    // ------------------------------------------------------------------ the clock

    private void step() {
        if (ended) return;
        viewers.removeIf(p -> !p.isOnline());
        if (viewers.isEmpty()) {
            end(CutsceneEndEvent.Cause.QUIT);
            return;
        }
        boolean jumped = false;
        if (seekTo != null) {
            tick = seekTo;
            processed = tick - 1;
            seekTo = null;
            jumped = true;
        } else if (paused) {
            if (dialogDone()) paused = false;
        } else {
            tick++;
        }
        if (tick >= scene.length) {
            end(CutsceneEndEvent.Cause.FINISHED);
            return;
        }
        boolean moved = tick != processed;
        if (moved) fireBetween(processed, tick);
        if (ended) return;
        if (moved || jumped) {
            for (Cast.Member m : members.values()) {
                try {
                    m.update(tick, jumped);
                } catch (RuntimeException e) {
                    plugin.getLogger().warning("Actor " + m.actor.id + " in " + scene.id + ": " + e);
                    m.failed = true;
                }
            }
            particles();
        }
        debris.tick(tick);
        moveCameras(tick, jumped || processed < 0);
        attach();
        skips();
        if (ended) return;
        screen.tick(tick);
        processed = tick;
    }

    /** Everything that happens at a moment between {@code after} (excluded) and {@code upTo} (included). */
    private void fireBetween(int after, int upTo) {
        for (SceneEvent e : Sampler.ordered(scene.events, x -> x.t)) {
            if (e.t > after && e.t <= upTo) event(e);
        }
        for (ScreenItem s : screenItems) {
            if (s.t > after && s.t <= upTo) screen.fire(s, upTo);
        }
        if (scene.actors != null) {
            for (Actor a : scene.actors) {
                if (a == null || a.clips == null) continue;
                for (Clip c : a.clips) {
                    if (c != null && c.t > after && c.t <= upTo) actorMoment(a, c);
                }
            }
        }
        for (Marker m : Sampler.ordered(scene.markers, x -> x.t)) {
            if (m.t > after && m.t <= upTo && m.name != null) Bukkit.getPluginManager().callEvent(new CutsceneMarkerEvent(this, m.name));
        }
    }

    /**
     * Every camera's display to where its camera is at {@code t}, except the live
     * one during a blended shot: that one is put where {@link Sampler#livePose}
     * says, which starts at the old camera and glides to its own pose, so the
     * viewer, already on it, sees a move rather than a cut. It is snapped there
     * on the cut itself, from its own far-off spot.
     */
    private void moveCameras(int t, boolean snap) {
        Camera now = Sampler.liveCamera(scene, t);
        boolean changed = now != live;
        live = now;
        livePose = Sampler.livePose(scene, t);
        if (scene.cameras != null) {
            for (Camera c : scene.cameras) {
                ItemDisplay d = c == null ? null : cameras.get(c.id);
                if (d == null || !d.isValid()) continue;
                Sampler.Pose pose = c == now && livePose != null ? livePose : Sampler.cameraPose(scene, c, t);
                if (pose == null) continue;
                boolean jump = snap || (c == now && changed);
                if (jump) Stage.glide(d, 0);
                Stage.move(d, at(pose));
                if (jump) Stage.glide(d, 2);
            }
        }
    }

    private ItemDisplay liveDisplay() {
        ItemDisplay d = live == null ? null : cameras.get(live.id);
        return d != null ? d : cameras.values().iterator().next();
    }

    /** Keeps every viewer on the live camera: after a cut, after Spigot let them go, and twice as they join. */
    private void attach() {
        ItemDisplay cam = liveDisplay();
        for (Player p : viewers) {
            int since = joinedAt.merge(p.getUniqueId(), 1, Integer::sum);
            switching = true;
            try {
                if (p.getGameMode() != GameMode.SPECTATOR) p.setGameMode(GameMode.SPECTATOR);
                if (since == 3 || since == 10) {
                    // The client may not have had the display yet when it was first
                    // told to look through it, and silently ignores that: tell it again.
                    p.setSpectatorTarget(null);
                }
                if (p.getSpectatorTarget() != cam) p.setSpectatorTarget(cam);
            } catch (RuntimeException ignored) {
                // A camera in another world for a tick: next tick.
            } finally {
                switching = false;
            }
        }
    }

    /** {@code self}, {@code anyone} or {@code majority}: what one viewer's skip does. */
    private String skipMode() {
        String m = scene.settings == null ? null : scene.settings.skipMode;
        return "anyone".equals(m) || "majority".equals(m) ? m : "self";
    }

    private boolean skippable() {
        return scene.settings != null && "sneak".equals(scene.settings.skip);
    }

    private void skips() {
        if (!skippable()) return;
        String mode = skipMode();
        int holding = 0;
        for (Player p : List.copyOf(viewers)) {
            if (p.isSneaking()) {
                int held = sneak.merge(p.getUniqueId(), 1, Integer::sum);
                if (held >= 20) {
                    if (mode.equals("self")) {
                        leave(p, CutsceneEndEvent.Cause.SKIPPED);
                        if (ended) return;
                    } else if (mode.equals("anyone")) {
                        end(CutsceneEndEvent.Cause.SKIPPED);
                        return;
                    } else {
                        holding++;
                    }
                }
            } else {
                sneak.remove(p.getUniqueId());
                if (mode.equals("majority") && votes.contains(p.getUniqueId())) holding++;
            }
        }
        if (mode.equals("majority")) countVotes(holding);
    }

    /** Majority: more than half the viewers holding sneak (or having typed /cutscene skip) ends it for all. */
    private void countVotes(int wanting) {
        int need = viewers.size() / 2 + 1;
        if (wanting >= need) {
            end(CutsceneEndEvent.Cause.SKIPPED);
            return;
        }
        if (wanting != lastVoteCount) {
            lastVoteCount = wanting;
            if (wanting > 0) {
                for (Player p : viewers) {
                    plugin.messages().send(p, "skip-vote", "count", String.valueOf(wanting), "need", String.valueOf(need));
                }
            }
        }
    }

    /**
     * {@code /cutscene skip} from a viewer: under {@code self} they leave, under
     * {@code anyone} it ends for everybody, under {@code majority} it is their
     * vote, kept until the scene ends. False when the scene cannot be skipped.
     */
    public boolean requestSkip(Player p) {
        if (!viewers.contains(p)) return false;
        switch (skipMode()) {
            case "anyone" -> end(CutsceneEndEvent.Cause.SKIPPED);
            case "majority" -> {
                if (viewers.size() <= 1) {
                    leave(p, CutsceneEndEvent.Cause.SKIPPED);
                } else {
                    votes.add(p.getUniqueId());
                    int wanting = 0;
                    for (Player v : viewers) {
                        if (votes.contains(v.getUniqueId()) || sneak.getOrDefault(v.getUniqueId(), 0) >= 20) wanting++;
                    }
                    countVotes(wanting);
                }
            }
            default -> leave(p, CutsceneEndEvent.Cause.SKIPPED);
        }
        return true;
    }

    private boolean dialogDone() {
        if (System.currentTimeMillis() - pausedAt > plugin.settings().dialogPauseSeconds() * 1000L) return true;
        if (System.currentTimeMillis() - pausedAt < 500) return false;
        for (Player p : viewers) {
            if (engine.dialogs().showing(p).isPresent()) return false;
        }
        return true;
    }

    void pauseForDialog() {
        paused = true;
        pausedAt = System.currentTimeMillis();
        dialogShown = true;
    }

    // ------------------------------------------------------------------ moments

    private void event(SceneEvent e) {
        if (e.kind == null) return;
        double vol = e.volume != null ? e.volume : 1;
        double pitch = e.pitch != null ? e.pitch : 1;
        Location at = e.pos != null && e.pos.length >= 3 ? at(e.pos, e.yaw == null ? 0 : e.yaw, 0) : null;
        switch (e.kind) {
            case "sound" -> {
                if (e.id != null) playSound(e.id, at, vol, pitch);
            }
            case "music" -> ContentId.parse(e.id == null ? "" : e.id).ifPresent(id -> {
                for (Player p : viewers) musicStarted |= engine.music().play(p, id);
            });
            case "vfx" -> {
                if (at != null) vfx(e.id, at, viewers, null);
            }
            case "particles" -> {
                if (at == null) return;
                burst(e.id, at, e.count, e.spread, e.speed);
                if (e.length != null && e.length > 1) {
                    timedParticles.add(e);
                    particleBursts.add(new int[]{timedParticles.size() - 1, e.t + e.length});
                }
            }
            case "block" -> {
                if (at == null || e.value == null) return;
                BlockData data;
                try {
                    data = Bukkit.createBlockData(e.value);
                } catch (IllegalArgumentException ex) {
                    plugin.getLogger().warning("Scene " + scene.id + ": '" + e.value + "' is not block data.");
                    return;
                }
                show(at.getBlock().getLocation(), data);
            }
            case "command" -> command(e.text);
            case "event" -> {
                if (e.text != null) Bukkit.getPluginManager().callEvent(new CutsceneEvent(this, e.text));
            }
            case "time" -> {
                try {
                    long time = Long.parseLong(e.value == null ? "" : e.value.trim());
                    for (Player p : viewers) p.setPlayerTime(Math.floorMod(time, 24000L), false);
                    timeChanged = true;
                } catch (NumberFormatException ex) {
                    plugin.getLogger().warning("Scene " + scene.id + ": time '" + e.value + "' is not a number.");
                }
            }
            case "weather" -> {
                WeatherType w = "clear".equalsIgnoreCase(e.value) ? WeatherType.CLEAR : WeatherType.DOWNFALL;
                for (Player p : viewers) p.setPlayerWeather(w);
                weatherChanged = true;
            }
            case "branch" -> branch(e);
            case "effect" -> effect(e);
            case "explosion" -> {
                if (at != null) explosion(e, at);
            }
            case "open" -> {
                if (at != null) open(e, at);
            }
            default -> {
            }
        }
    }

    private void command(String text) {
        if (text == null || text.isBlank()) return;
        String c = text.startsWith("/") ? text.substring(1) : text;
        if (allowedCommands != null && !allowedCommands.contains(text)) {
            for (Player p : viewers) plugin.messages().send(p, "preview-command-skipped", "command", c);
            return;
        }
        if (c.contains("{player}") || c.indexOf('%') >= 0) {
            for (Player p : List.copyOf(viewers)) Bukkit.dispatchCommand(Bukkit.getConsoleSender(), Placeholders.fill(engine, p, c));
        } else {
            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), c);
        }
    }

    // ------------------------------------------------------------------ branches, effects, set pieces

    /** Tests the branch's condition for the first viewer and jumps to the marker it names. */
    private void branch(SceneEvent e) {
        if (viewers.isEmpty()) return;
        boolean holds = Condition.test(e.condition, facts(viewers.get(0)));
        String marker = holds ? e.then : e.orElse;
        if (marker == null || marker.isBlank()) return;
        Marker target = marker(marker);
        if (target == null) {
            plugin.getLogger().warning("Scene " + scene.id + ": a branch names the marker '" + marker + "', which it does not have.");
            return;
        }
        if (target.t == e.t) {
            // Jumping onto its own tick would run it again every tick.
            plugin.getLogger().warning("Scene " + scene.id + ": the branch at tick " + e.t + " jumps to its own tick; ignored.");
            return;
        }
        jump(marker);
    }

    private Marker marker(String name) {
        if (scene.markers == null) return null;
        for (Marker m : scene.markers) {
            if (m != null && name.equalsIgnoreCase(m.name)) return m;
        }
        return null;
    }

    /** What a condition knows about a viewer. Their world is the one they were in before the scene. */
    Condition.Facts facts(Player p) {
        return new Condition.Facts() {
            @Override
            public boolean has(String kind, String arg) {
                return switch (kind) {
                    case "perm" -> p.hasPermission(arg);
                    case "tag" -> p.getScoreboardTags().contains(arg);
                    case "seen" -> plugin.stats().watched(p.getUniqueId(), arg);
                    case "world" -> {
                        Stranded.State state = saved.get(p.getUniqueId());
                        Location was = state == null ? null : Stranded.location(state);
                        World w = was != null && was.getWorld() != null ? was.getWorld() : p.getWorld();
                        yield w.getName().equalsIgnoreCase(arg);
                    }
                    case "holding" -> holds(p, arg);
                    default -> false;
                };
            }

            @Override
            public String fill(String text) {
                return Placeholders.fill(engine, p, text);
            }
        };
    }

    private boolean holds(Player p, String id) {
        org.bukkit.inventory.ItemStack stack = p.getInventory().getItemInMainHand();
        if (stack == null || stack.getType().isAir()) return false;
        String want = id.trim().toLowerCase(Locale.ROOT);
        Optional<ContentId> content = engine.items().idOf(stack);
        if (content.isPresent() && content.get().toString().equalsIgnoreCase(want)) return true;
        String key = stack.getType().getKey().toString();
        return key.equals(want) || key.equals("minecraft:" + want);
    }

    private void effect(SceneEvent e) {
        if (e.id == null || e.id.isBlank()) return;
        NamespacedKey key = NamespacedKey.fromString(e.id.trim().toLowerCase(Locale.ROOT));
        PotionEffectType type = key == null ? null : Registry.EFFECT.get(key);
        if (type == null) {
            plugin.getLogger().warning("Scene " + scene.id + ": '" + e.id + "' is not a potion effect.");
            return;
        }
        int length = e.length != null && e.length > 0 ? e.length : 100;
        int amplifier = Math.max(0, Math.min(255, (e.level != null ? e.level : 1) - 1));
        // Stranded.restore takes every effect off and gives back the viewer's own as they leave.
        for (Player p : viewers) p.addPotionEffect(new PotionEffect(type, length, amplifier, false, false, false));
    }

    /** A blast: its flash and sound, and with {@code breaks} the blocks around it vanish and fly. */
    private void explosion(SceneEvent e, Location at) {
        double radius = Math.max(0.5, Math.min(6, e.spread != null ? e.spread : 3));
        float volume = (float) (e.volume != null ? e.volume : 4);
        float pitch = (float) (e.pitch != null ? e.pitch : 1);
        Particle big = particle("explosion_emitter");
        if (big == null) big = particle("explosion_huge");
        Particle small = particle("explosion");
        if (small == null) small = particle("explosion_large");
        for (Player p : viewers) {
            p.playSound(at, "minecraft:entity.generic.explode", SoundCategory.MASTER, volume, pitch);
            if (big != null) p.spawnParticle(big, at, 1, 0, 0, 0, 0);
            if (small != null) p.spawnParticle(small, at, (int) Math.ceil(radius * 3), radius / 2, radius / 2, radius / 2, 0);
        }
        if (!e.breaks) return;
        List<org.bukkit.block.Block> broken = new ArrayList<>();
        int r = (int) Math.ceil(radius);
        for (int dx = -r; dx <= r; dx++) {
            for (int dy = -r; dy <= r; dy++) {
                for (int dz = -r; dz <= r; dz++) {
                    if (dx * dx + dy * dy + dz * dz > radius * radius) continue;
                    org.bukkit.block.Block b = at.getWorld().getBlockAt(at.getBlockX() + dx, at.getBlockY() + dy, at.getBlockZ() + dz);
                    BlockData seen = shown.get(b.getLocation());
                    Material m = seen != null ? seen.getMaterial() : b.getType();
                    if (m.isAir() || b.isLiquid() || m == Material.BEDROCK || m == Material.BARRIER) continue;
                    broken.add(b);
                }
            }
        }
        if (broken.isEmpty()) return;
        BlockData air = Material.AIR.createBlockData();
        int max = e.count != null ? Math.max(0, Math.min(200, e.count)) : 60;
        int life = e.length != null && e.length > 0 ? Math.min(400, e.length) : 60;
        debris.burst(plugin, at, broken, viewers, max, life, tick);
        for (org.bukkit.block.Block b : broken) show(b.getLocation(), air);
    }

    /** A door, trapdoor or gate opening or closing, for the viewers, with its sound. */
    private void open(SceneEvent e, Location at) {
        org.bukkit.block.Block b = at.getBlock();
        BlockData now = shown.getOrDefault(b.getLocation(), b.getBlockData());
        if (!(now instanceof Openable o)) {
            plugin.getLogger().warning("Scene " + scene.id + ": the open event at tick " + e.t + " is not on a door, trapdoor or gate.");
            return;
        }
        String how = e.value == null ? "toggle" : e.value.toLowerCase(Locale.ROOT);
        boolean open = how.equals("open") || (!how.equals("close") && !o.isOpen());
        Openable next = (Openable) now.clone();
        next.setOpen(open);
        show(b.getLocation(), next);
        if (next instanceof Door door) {
            org.bukkit.block.Block other = door.getHalf() == Bisected.Half.BOTTOM ? b.getRelative(0, 1, 0) : b.getRelative(0, -1, 0);
            BlockData otherNow = shown.getOrDefault(other.getLocation(), other.getBlockData());
            if (otherNow instanceof Door od) {
                Door on = (Door) od.clone();
                on.setOpen(open);
                show(other.getLocation(), on);
            }
        }
        String name = now.getMaterial().getKey().getKey();
        String sound;
        if (name.contains("fence_gate")) sound = "block.fence_gate.";
        else if (name.equals("iron_trapdoor")) sound = "block.iron_trapdoor.";
        else if (name.equals("iron_door")) sound = "block.iron_door.";
        else if (name.contains("copper") && name.contains("trapdoor")) sound = "block.copper_trapdoor.";
        else if (name.contains("copper")) sound = "block.copper_door.";
        else if (name.contains("trapdoor")) sound = "block.wooden_trapdoor.";
        else sound = "block.wooden_door.";
        String event = "minecraft:" + sound + (open ? "open" : "close");
        for (Player p : viewers) p.playSound(b.getLocation().add(0.5, 0.5, 0.5), event, SoundCategory.BLOCKS, 1, 1);
    }

    /** Shows the viewers {@code data} at a block until the end. */
    private void show(Location block, BlockData data) {
        for (Player p : viewers) p.sendBlockChange(block, data);
        if (shown.put(block, data) == null) blocks.add(block);
    }

    private void actorMoment(Actor a, Clip c) {
        if (c.kind == null) return;
        Cast.Member m = members.get(a.id);
        Location at = m == null ? null : m.location();
        if (at == null) return;
        switch (c.kind) {
            case "sound" -> {
                if (c.id != null) playSound(c.id, at, c.volume != null ? c.volume : 1, c.pitch != null ? c.pitch : 1);
            }
            case "vfx" -> vfx(c.id, at, audience(a) == null ? viewers : audience(a), m.entity());
            default -> {
            }
        }
    }

    /** Particles from actor clips and timed particle events, every tick they last. */
    private void particles() {
        if (scene.actors != null) {
            for (Actor a : scene.actors) {
                if (a == null || a.clips == null) continue;
                for (Clip c : a.clips) {
                    if (c == null || !"particles".equals(c.kind)) continue;
                    int length = c.length != null && c.length > 0 ? c.length : 1;
                    if (tick < c.t || tick >= c.t + length) continue;
                    Cast.Member m = members.get(a.id);
                    Location at = m == null ? null : m.location();
                    if (at == null) continue;
                    if (c.offset != null && c.offset.length >= 3) at = at.clone().add(c.offset[0], c.offset[1], c.offset[2]);
                    burst(c.id, at, c.count, c.spread, c.speed);
                }
            }
        }
        for (int[] b : particleBursts) {
            SceneEvent e = timedParticles.get(b[0]);
            if (tick > e.t && tick < b[1]) burst(e.id, at(e.pos, 0, 0), e.count, e.spread, e.speed);
        }
    }

    private void burst(String id, Location at, Integer count, Double spread, Double speed) {
        Particle particle = particle(id);
        if (particle == null) return;
        double s = spread != null ? spread : 0.2;
        int n = count != null ? Math.max(1, Math.min(500, count)) : 8;
        for (Player p : viewers) p.spawnParticle(particle, at, n, s, s, s, speed != null ? speed : 0);
    }

    static Particle particle(String id) {
        if (id == null) return null;
        String name = id.toLowerCase(Locale.ROOT);
        if (name.startsWith("minecraft:")) name = name.substring("minecraft:".length());
        for (Particle p : Particle.values()) {
            if (p.getKey().getKey().equals(name) || p.name().equalsIgnoreCase(name)) {
                return p.getDataType() == Void.class ? p : null;
            }
        }
        return null;
    }

    private void vfx(String id, Location at, List<Player> audience, Entity follow) {
        Optional<ContentId> vid = ContentId.parse(id == null ? "" : id);
        if (vid.isEmpty() || viewers.isEmpty()) return;
        VfxOptions.Builder b = VfxOptions.builder().audience(audience);
        if (follow != null) b.follow(follow);
        engine.vfx().play(vid.get(), at, viewers.get(0), b.build());
    }

    /** A sound by content id or vanilla event, at a place or (null) at each viewer. */
    void playSound(String id, Location at, double volume, double pitch) {
        String event = id;
        Optional<SoundInfo> info = engine.sounds().info(id);
        if (info.isPresent()) event = info.get().event();
        for (Player p : viewers) {
            // With no place, the sound rides the viewer, so a cut to another camera mid-line
            // does not leave it behind: played at their location, a mono voice line faded out
            // or stopped when the camera moved away.
            if (at != null) p.playSound(at, event, SoundCategory.MASTER, (float) volume, (float) pitch);
            else p.playSound(p, event, SoundCategory.MASTER, (float) volume, (float) pitch);
        }
    }

    // ------------------------------------------------------------------ Cast.Context

    @Override
    public CutscenesPlugin plugin() {
        return plugin;
    }

    @Override
    public SceneWire.Scene scene() {
        return scene;
    }

    @Override
    public World world() {
        return world;
    }

    @Override
    public Location at(double[] pos, double yaw, double pitch) {
        double[] w = anchor.world(pos);
        return new Location(world, w[0], w[1], w[2], anchor.yaw(yaw), (float) pitch);
    }

    private Location at(Sampler.Pose pose) {
        return at(pose.pos(), pose.yaw(), pose.pitch());
    }

    @Override
    public List<Player> viewers() {
        return List.copyOf(viewers);
    }

    @Override
    public List<Player> audience(Actor actor) {
        return "everyone".equals(actor.audience) ? null : List.copyOf(viewers);
    }

    @Override
    public Player viewerInSlot(int slot) {
        int slots = scene.settings != null && scene.settings.viewerSlots != null ? scene.settings.viewerSlots : 1;
        return slot >= 0 && slot < slots && slot < viewers.size() ? viewers.get(slot) : null;
    }

    @Override
    public ActorClock.Lengths lengths() {
        return lengths;
    }

    @Override
    public double[] seat(Actor vehicle, int index) {
        VehicleInfo info = ContentId.parse(vehicle.ref == null ? "" : vehicle.ref).flatMap(id -> engine.vehicles().info(id)).orElse(null);
        if (info == null || index < 0 || index >= info.seats().size()) return null;
        VehicleSeat s = info.seats().get(index);
        return new double[]{s.x(), s.y(), s.z()};
    }

    List<ScreenItem> screenItems() {
        return screenItems;
    }

    boolean holds(Player p) {
        return viewers.contains(p);
    }

    boolean preview() {
        return preview;
    }

    // ------------------------------------------------------------------ ending

    /** One viewer leaves; the run ends with them if they were the last. */
    void leave(Player p, CutsceneEndEvent.Cause cause) {
        if (!viewers.contains(p)) return;
        putBack(p);
        viewers.remove(p);
        manager.forget(p);
        if (!preview) plugin.stats().left(scene.id, p.getUniqueId(), cause, tick());
        if (cause == CutsceneEndEvent.Cause.SKIPPED && !viewers.isEmpty()) plugin.messages().send(p, "skipped");
        afterwards(List.of(p), cause);
        if (viewers.isEmpty()) end(cause);
    }

    /**
     * What the scene says happens once it is over ({@code settings.after}):
     * console commands for each viewer where they now stand, then the next
     * scene for them together. A tick later, so they are out of this run
     * first. Only when it played to the end, or also on a skip with
     * {@code always}; never in a preview, which runs no command the saved
     * scene does not and chains nothing.
     */
    private void afterwards(List<Player> who, CutsceneEndEvent.Cause cause) {
        SceneWire.After a = scene.settings == null ? null : scene.settings.after;
        if (a == null || who.isEmpty()) return;
        boolean go = cause == CutsceneEndEvent.Cause.FINISHED || (a.always && cause == CutsceneEndEvent.Cause.SKIPPED);
        if (!go) return;
        boolean hasCommands = a.commands != null && !a.commands.isEmpty();
        boolean hasNext = a.scene != null && !a.scene.isBlank();
        if (!hasCommands && !hasNext) return;
        if (preview) {
            for (Player p : who) plugin.messages().send(p, "preview-after-skipped");
            return;
        }
        List<Player> list = List.copyOf(who);
        Tasks.globalLater(plugin, () -> {
            if (hasCommands) {
                for (String raw : a.commands) {
                    if (raw == null || raw.isBlank()) continue;
                    String c = raw.startsWith("/") ? raw.substring(1) : raw;
                    for (Player p : list) {
                        if (p.isOnline()) Bukkit.dispatchCommand(Bukkit.getConsoleSender(), Placeholders.fill(engine, p, c));
                    }
                }
            }
            if (hasNext) {
                List<Player> still = new ArrayList<>();
                for (Player p : list) {
                    if (p.isOnline() && manager.runOfInternal(p).isEmpty()) still.add(p);
                }
                if (!still.isEmpty() && manager.playNext(a.scene.trim(), still, playedAt).isEmpty()) {
                    plugin.getLogger().warning("Scene " + scene.id + " is followed by '" + a.scene + "', which could not play.");
                }
            }
        }, 1L);
    }

    private void putBack(Player p) {
        Stranded.State state = saved.get(p.getUniqueId());
        screen.clear(p);
        for (Location b : blocks) p.sendBlockChange(b, b.getBlock().getBlockData());
        if (timeChanged) p.resetPlayerTime();
        if (weatherChanged) p.resetPlayerWeather();
        if (musicStarted) engine.music().stop(p);
        if (dialogShown && engine.dialogs().showing(p).isPresent()) engine.dialogs().close(p);
        Location to = null;
        String end = scene.settings == null ? "return" : scene.settings.end;
        if ("stay".equals(end) && livePose != null) {
            to = at(livePose);
        } else if ("position".equals(end) && scene.settings.endPosition != null && scene.settings.endPosition.pos != null) {
            to = at(scene.settings.endPosition.pos, scene.settings.endPosition.yaw, scene.settings.endPosition.pitch);
        }
        if (to == null && state != null) to = Stranded.location(state);
        switching = true;
        try {
            if (p.getSpectatorTarget() != null) p.setSpectatorTarget(null);
            if (state != null) Stranded.restore(p, state);
            else p.setGameMode(Bukkit.getDefaultGameMode());
            if (to != null) Stage.move(p, to);
        } finally {
            switching = false;
        }
        unhide(p);
        plugin.stranded().forget(p.getUniqueId());
    }

    private void unhide(Player p) {
        for (Player o : Bukkit.getOnlinePlayers()) {
            if (o.equals(p)) continue;
            Optional<Run> theirs = manager.runOfInternal(o);
            boolean otherRun = theirs.isPresent() && theirs.get() != this;
            if (!otherRun) {
                o.showPlayer(plugin, p);
                p.showPlayer(plugin, o);
            }
        }
    }

    void end(CutsceneEndEvent.Cause cause) {
        if (ended) return;
        ended = true;
        if (timer != null) timer.cancel();
        List<Player> leaving = List.copyOf(viewers);
        // One viewer whose state will not go back must not leave the rest in
        // spectator, the actors standing and themselves counted as watching.
        for (Player p : leaving) {
            try {
                putBack(p);
            } catch (RuntimeException e) {
                plugin.getLogger().warning("Could not put " + p.getName() + " back after scene " + scene.id + ": " + e);
            }
            manager.forget(p);
            if (!preview) plugin.stats().left(scene.id, p.getUniqueId(), cause, tick());
        }
        try {
            afterwards(leaving, cause);
        } catch (RuntimeException e) {
            plugin.getLogger().warning("Scene " + scene.id + "'s ending could not run: " + e);
        }
        debris.clear();
        for (Cast.Member m : members.values()) {
            try {
                m.despawn();
            } catch (RuntimeException ignored) {
                // Gone already.
            }
        }
        for (ItemDisplay d : cameras.values()) d.remove();
        screen.clear();
        viewers.clear();
        manager.ended(this);
        Bukkit.getPluginManager().callEvent(new CutsceneEndEvent(this, cause));
    }

    // ------------------------------------------------------------------ CutsceneRun

    @Override
    public int tick() {
        return Math.max(0, tick);
    }

    @Override
    public boolean paused() {
        return paused;
    }

    @Override
    public boolean ended() {
        return ended;
    }

    @Override
    public void seek(int t) {
        if (ended) return;
        seekTo = Math.max(0, Math.min(scene.length - 1, t));
    }

    @Override
    public boolean jump(String marker) {
        if (scene.markers == null || marker == null) return false;
        for (Marker m : scene.markers) {
            if (m != null && marker.equalsIgnoreCase(m.name)) {
                seek(m.t);
                paused = false;
                return true;
            }
        }
        return false;
    }

    @Override
    public void stop() {
        end(CutsceneEndEvent.Cause.STOPPED);
    }

    /** A set of every viewer's id, for the listener. */
    Set<UUID> viewerIds() {
        Set<UUID> ids = new HashSet<>();
        for (Player p : viewers) ids.add(p.getUniqueId());
        return ids;
    }
}
