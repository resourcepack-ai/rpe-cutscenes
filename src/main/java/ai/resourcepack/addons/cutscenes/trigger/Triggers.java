package ai.resourcepack.addons.cutscenes.trigger;

import ai.resourcepack.addons.cutscenes.CutscenesPlugin;
import ai.resourcepack.addons.cutscenes.play.Anchor;
import ai.resourcepack.addons.cutscenes.scene.Scenes;
import ai.resourcepack.addons.cutscenes.wire.SceneWire;
import ai.resourcepack.common.scheduler.Tasks;
import ai.resourcepack.engine.api.ContentId;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerAdvancementDoneEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.EventExecutor;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Scenes that start on their own. Each trigger kind is a list of armed
 * triggers rebuilt from the scenes, and a listener that looks through its list:
 *
 * <ul>
 *   <li>{@code region}: a player walks into a box of the area (on the way IN,
 *   so standing in it does not replay the scene every step);</li>
 *   <li>{@code join}: a player joins;</li>
 *   <li>{@code entity}: a player right-clicks an entity tagged {@code cutscene:<scene id>};</li>
 *   <li>{@code block}: a player right-clicks a block inside a box of the area;</li>
 *   <li>{@code world}: a player arrives in a world;</li>
 *   <li>{@code respawn}: a player respawns after dying;</li>
 *   <li>{@code advancement}: a player earns an advancement;</li>
 *   <li>{@code item}: a player right-clicks holding an item;</li>
 *   <li>{@code npc}: a player right-clicks a Citizens NPC (by reflection: Citizens is optional);</li>
 *   <li>{@code mythic}: a MythicMobs mob spawns (by reflection, the same), for everyone near it.</li>
 * </ul>
 *
 * <p>A trigger marked {@code once} is remembered per player in
 * {@code data/seen.yml}, keyed by scene and trigger index; one with a
 * {@code cooldown} remembers when it last fired for each player in
 * {@code data/cooldowns.yml}. Both survive restarts.
 *
 * <p>A trigger's {@code at} plays a portable scene at the player or at the
 * thing they set it off with, rather than in the scene's own area.
 */
public final class Triggers implements Listener {

    enum Kind { REGION, JOIN, ENTITY, BLOCK, WORLD, RESPAWN, ADVANCEMENT, ITEM, NPC, MYTHIC }

    private record Armed(SceneWire.Scene scene, SceneWire.Trigger trigger, int index) {
        String key() {
            return scene.id + "#" + index;
        }
    }

    private final CutscenesPlugin plugin;
    private final File seenFile;
    private final File cooldownFile;
    private final Map<UUID, Set<String>> seen = new ConcurrentHashMap<>();
    private final Map<UUID, Map<String, Long>> cooldowns = new ConcurrentHashMap<>();
    /** Per player, the region triggers they are standing in now. */
    private final Map<UUID, Set<String>> inside = new ConcurrentHashMap<>();
    private final Set<String> warned = ConcurrentHashMap.newKeySet();
    private volatile Map<Kind, List<Armed>> armed = new EnumMap<>(Kind.class);
    /** Per file, the newest text not yet written: see {@link #write}. */
    private final Map<String, AtomicReference<String>> unwritten = new ConcurrentHashMap<>();
    private Listener mythicListener;

    public Triggers(CutscenesPlugin plugin) {
        this.plugin = plugin;
        this.seenFile = new File(plugin.getDataFolder(), "data/seen.yml");
        this.cooldownFile = new File(plugin.getDataFolder(), "data/cooldowns.yml");
        loadSeen();
        loadCooldowns();
    }

    /** Re-reads every scene's triggers. Call after the scenes change. */
    public void rebuild() {
        Map<Kind, List<Armed>> next = new EnumMap<>(Kind.class);
        for (Kind k : Kind.values()) next.put(k, new ArrayList<>());
        for (Scenes.Entry entry : plugin.scenes().all()) {
            SceneWire.Scene s = entry.scene();
            if (s.settings == null || s.settings.triggers == null) continue;
            int i = 0;
            for (SceneWire.Trigger t : s.settings.triggers) {
                if (t != null && t.kind != null) {
                    Kind k;
                    try {
                        k = Kind.valueOf(t.kind.toUpperCase(Locale.ROOT));
                    } catch (IllegalArgumentException e) {
                        k = null;
                    }
                    boolean boxed = k == Kind.REGION || k == Kind.BLOCK;
                    if (k != null && (!boxed || (t.region != null && t.region.min != null && t.region.max != null))) {
                        next.get(k).add(new Armed(s, t, i));
                    }
                }
                i++;
            }
        }
        armed = next;
        registerMythic(!next.get(Kind.MYTHIC).isEmpty());
    }

    private List<Armed> armed(Kind k) {
        List<Armed> l = armed.get(k);
        return l == null ? List.of() : l;
    }

    // ------------------------------------------------------------------ firing

    /**
     * Plays the scene for {@code p} (and, for {@code who: nearby}, everyone
     * near them) if the trigger lets it. {@code target} is what they set it off
     * with, where {@code at: target} plays it.
     */
    private void fire(Armed a, Player p, Location target) {
        List<Player> viewers = new ArrayList<>();
        if (!allowed(a, p)) return;
        viewers.add(p);
        SceneWire.Trigger t = a.trigger();
        if ("nearby".equals(t.who)) {
            double r = t.radius != null && t.radius > 0 ? t.radius : 8;
            for (Player o : p.getWorld().getPlayers()) {
                if (o.equals(p) || o.getLocation().distanceSquared(p.getLocation()) > r * r) continue;
                if (allowed(a, o)) viewers.add(o);
            }
        }
        play(a, viewers, where(a, p.getLocation(), target));
    }

    /** Whether a trigger may fire for this player now: permission, not watching, once, cooldown. */
    private boolean allowed(Armed a, Player p) {
        SceneWire.Trigger t = a.trigger();
        if (t.permission != null && !t.permission.isBlank() && !p.hasPermission(t.permission)) return false;
        if (plugin.runs().runOf(p).isPresent()) return false;
        if (t.once && seen(p.getUniqueId()).contains(a.key())) return false;
        if (t.cooldown != null && t.cooldown > 0) {
            Long last = cooldowns.getOrDefault(p.getUniqueId(), Map.of()).get(a.key());
            return last == null || System.currentTimeMillis() - last >= t.cooldown * 1000L;
        }
        return true;
    }

    /** Where a trigger plays its scene: null for its own area. */
    private Location where(Armed a, Location player, Location target) {
        String at = a.trigger().at;
        if (at == null || at.equals("home")) return null;
        if (!Anchor.portable(a.scene())) {
            if (warned.add(a.key())) {
                plugin.getLogger().warning("Scene " + a.scene().id + "'s trigger " + (a.index() + 1) + " plays it at the "
                        + at + ", but the scene has no anchor. It plays in its own area until it has one.");
            }
            return null;
        }
        Location l = at.equals("target") && target != null ? target : player;
        return l == null ? null : l.clone();
    }

    private void play(Armed a, List<Player> viewers, Location at) {
        if (viewers.isEmpty()) return;
        SceneWire.Trigger t = a.trigger();
        boolean ok = at == null ? plugin.runs().play(a.scene().id, viewers).isPresent()
                : plugin.runs().play(a.scene().id, viewers, at).isPresent();
        if (!ok) return;
        if (t.once) {
            for (Player v : viewers) seen(v.getUniqueId()).add(a.key());
            saveSeen();
        }
        if (t.cooldown != null && t.cooldown > 0) {
            long now = System.currentTimeMillis();
            for (Player v : viewers) cooldowns.computeIfAbsent(v.getUniqueId(), k -> new ConcurrentHashMap<>()).put(a.key(), now);
            saveCooldowns();
        }
    }

    private Set<String> seen(UUID id) {
        return seen.computeIfAbsent(id, k -> ConcurrentHashMap.newKeySet());
    }

    /** A block-centred place on top of a block, facing the way the player looks. */
    private static Location onTop(Block b, Player p) {
        Location l = b.getLocation().add(0.5, 1, 0.5);
        l.setYaw(p.getLocation().getYaw());
        return l;
    }

    private static boolean inBox(SceneWire.Scene s, SceneWire.Box b, Location to) {
        if (to.getWorld() == null || !to.getWorld().getName().equals(s.area.world)) return false;
        double x = to.getX() - s.area.min[0];
        double y = to.getY() - s.area.min[1];
        double z = to.getZ() - s.area.min[2];
        return x >= Math.min(b.min[0], b.max[0]) && x <= Math.max(b.min[0], b.max[0])
                && y >= Math.min(b.min[1], b.max[1]) && y <= Math.max(b.min[1], b.max[1])
                && z >= Math.min(b.min[2], b.max[2]) && z <= Math.max(b.min[2], b.max[2]);
    }

    private static boolean same(String a, String b) {
        return a != null && b != null && a.trim().equalsIgnoreCase(b.trim());
    }

    // ------------------------------------------------------------------ regions

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        Location to = event.getTo();
        if (to == null) return;
        Location from = event.getFrom();
        if (from.getBlockX() == to.getBlockX() && from.getBlockY() == to.getBlockY() && from.getBlockZ() == to.getBlockZ()
                && from.getWorld() == to.getWorld()) return;
        check(event.getPlayer(), to);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent event) {
        if (event.getTo() != null && plugin.runs().runOf(event.getPlayer()).isEmpty()) {
            Player p = event.getPlayer();
            Location to = event.getTo().clone();
            // Checked once they are there, so a scene is not started from where they were.
            Tasks.onLater(plugin, p, () -> check(p, to), 1L);
        }
    }

    private void check(Player p, Location to) {
        List<Armed> list = armed(Kind.REGION);
        if (list.isEmpty()) return;
        if (plugin.runs().runOf(p).isPresent()) return;
        Set<String> was = inside.computeIfAbsent(p.getUniqueId(), k -> new HashSet<>());
        for (Armed a : list) {
            boolean in = inBox(a.scene(), a.trigger().region, to);
            if (in && was.add(a.key())) fire(a, p, to);
            else if (!in) was.remove(a.key());
        }
    }

    // ------------------------------------------------------------------ joining, worlds, respawning

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        Player p = event.getPlayer();
        if (armed(Kind.JOIN).isEmpty()) return;
        // A moment after joining, once the stranded-state check and the resource packs have had their turn.
        Tasks.onLater(plugin, p, () -> {
            if (!p.isOnline()) return;
            for (Armed a : armed(Kind.JOIN)) {
                if (plugin.runs().runOf(p).isPresent()) return;
                fire(a, p, p.getLocation());
            }
        }, 40L);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorld(PlayerChangedWorldEvent event) {
        Player p = event.getPlayer();
        List<Armed> list = armed(Kind.WORLD);
        if (list.isEmpty() || plugin.runs().runOf(p).isPresent()) return;
        String world = p.getWorld().getName();
        // A moment later, so the world has loaded around them.
        Tasks.onLater(plugin, p, () -> {
            if (!p.isOnline() || !p.getWorld().getName().equals(world)) return;
            for (Armed a : list) {
                String want = a.trigger().value == null || a.trigger().value.isBlank() ? a.scene().area.world : a.trigger().value;
                if (same(want, world)) {
                    fire(a, p, p.getLocation());
                    return;
                }
            }
        }, 20L);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onRespawn(PlayerRespawnEvent event) {
        Player p = event.getPlayer();
        List<Armed> list = armed(Kind.RESPAWN);
        if (list.isEmpty()) return;
        Tasks.onLater(plugin, p, () -> {
            if (!p.isOnline() || p.isDead()) return;
            for (Armed a : list) {
                if (plugin.runs().runOf(p).isPresent()) return;
                fire(a, p, p.getLocation());
            }
        }, 20L);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onAdvancement(PlayerAdvancementDoneEvent event) {
        List<Armed> list = armed(Kind.ADVANCEMENT);
        if (list.isEmpty()) return;
        String key = event.getAdvancement().getKey().toString();
        for (Armed a : list) {
            String want = a.trigger().value == null ? "" : a.trigger().value.trim().toLowerCase(Locale.ROOT);
            if (!want.contains(":")) want = "minecraft:" + want;
            if (want.equals(key)) {
                Player p = event.getPlayer();
                Tasks.onLater(plugin, p, () -> {
                    if (p.isOnline()) fire(a, p, p.getLocation());
                }, 10L);
                return;
            }
        }
    }

    // ------------------------------------------------------------------ clicks

    /**
     * Not {@code ignoreCancelled}: Citizens cancels the click whenever its
     * NPCRightClickEvent was cancelled (by another plugin, as quest and shop
     * plugins do, or by its own name-tag rule on a protected NPC), and an npc
     * trigger has to fire for those too. A tagged entity still respects a
     * cancelled click.
     */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onInteractEntity(PlayerInteractEntityEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) return;
        Entity e = event.getRightClicked();
        Player p = event.getPlayer();
        Location target = e.getLocation();
        for (String tag : event.isCancelled() ? java.util.Set.<String>of() : e.getScoreboardTags()) {
            if (!tag.startsWith("cutscene:")) continue;
            String id = tag.substring("cutscene:".length());
            for (Armed a : armed(Kind.ENTITY)) {
                if (a.scene().id.equals(id)) {
                    fire(a, p, target);
                    return;
                }
            }
        }
        List<Armed> npcs = armed(Kind.NPC);
        if (!npcs.isEmpty() && e.hasMetadata("NPC")) {
            String[] npc = citizens(e);
            for (Armed a : npcs) {
                String want = a.trigger().value;
                if (want == null || want.isBlank()) continue;
                boolean match = npc != null ? (same(want, npc[0]) || same(Text.plainName(want), Text.plainName(npc[1])))
                        : same(Text.plainName(want), Text.plainName(e.getName()));
                if (match) {
                    fire(a, p, target);
                    return;
                }
            }
        }
    }

    /** A Citizens NPC's id and name, by reflection; null without Citizens. */
    private static String[] citizens(Entity e) {
        try {
            Class<?> api = Class.forName("net.citizensnpcs.api.CitizensAPI");
            Object registry = api.getMethod("getNPCRegistry").invoke(null);
            Object npc = registry.getClass().getMethod("getNPC", Entity.class).invoke(registry, e);
            if (npc == null) return null;
            Object id = npc.getClass().getMethod("getId").invoke(npc);
            Object name = npc.getClass().getMethod("getName").invoke(npc);
            return new String[]{String.valueOf(id), String.valueOf(name)};
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ex) {
            return null;
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onInteract(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) return;
        Action action = event.getAction();
        if (action != Action.RIGHT_CLICK_BLOCK && action != Action.RIGHT_CLICK_AIR) return;
        Player p = event.getPlayer();
        Block clicked = event.getClickedBlock();
        if (action == Action.RIGHT_CLICK_BLOCK && clicked != null && event.useInteractedBlock() != Event.Result.DENY) {
            Location centre = clicked.getLocation().add(0.5, 0.5, 0.5);
            for (Armed a : armed(Kind.BLOCK)) {
                if (inBox(a.scene(), a.trigger().region, centre)) {
                    fire(a, p, onTop(clicked, p));
                    return;
                }
            }
        }
        List<Armed> items = armed(Kind.ITEM);
        if (items.isEmpty() || event.useItemInHand() == Event.Result.DENY) return;
        ItemStack stack = event.getItem();
        if (stack == null || stack.getType().isAir()) return;
        Optional<ContentId> content = plugin.engine().items().idOf(stack);
        String vanilla = stack.getType().getKey().toString();
        for (Armed a : items) {
            String want = a.trigger().value == null ? "" : a.trigger().value.trim().toLowerCase(Locale.ROOT);
            if (want.isEmpty()) continue;
            boolean match = (content.isPresent() && content.get().toString().equalsIgnoreCase(want))
                    || vanilla.equals(want) || vanilla.equals("minecraft:" + want);
            if (match) {
                fire(a, p, clicked != null ? onTop(clicked, p) : p.getLocation());
                return;
            }
        }
    }

    // ------------------------------------------------------------------ MythicMobs

    /** Listens for MythicMobs' spawn event while some scene has a mythic trigger, by reflection. */
    private void registerMythic(boolean wanted) {
        if (!wanted) {
            if (mythicListener != null) {
                HandlerList.unregisterAll(mythicListener);
                mythicListener = null;
            }
            return;
        }
        if (mythicListener != null) return;
        if (Bukkit.getPluginManager().getPlugin("MythicMobs") == null) {
            plugin.getLogger().warning("A scene has a MythicMobs trigger, and MythicMobs is not on this server.");
            return;
        }
        try {
            @SuppressWarnings("unchecked")
            Class<? extends Event> type = (Class<? extends Event>) Class.forName("io.lumine.mythic.bukkit.events.MythicMobSpawnEvent");
            Method mobType = type.getMethod("getMobType");
            Method location = type.getMethod("getLocation");
            Listener l = new Listener() {
            };
            EventExecutor exec = (listener, event) -> {
                if (!type.isInstance(event)) return;
                try {
                    Object mt = mobType.invoke(event);
                    String name = String.valueOf(mt.getClass().getMethod("getInternalName").invoke(mt));
                    Location at = ((Location) location.invoke(event)).clone();
                    Bukkit.getScheduler().runTaskLater(plugin, () -> mythicSpawned(name, at), 1L);
                } catch (ReflectiveOperationException | RuntimeException ex) {
                    // A MythicMobs whose event looks different: nothing to do.
                }
            };
            Bukkit.getPluginManager().registerEvent(type, l, EventPriority.MONITOR, exec, plugin, true);
            mythicListener = l;
        } catch (ClassNotFoundException | NoSuchMethodException | ClassCastException e) {
            plugin.getLogger().warning("This MythicMobs has no spawn event this addon knows (" + e.getMessage() + "); mythic triggers are off.");
        }
    }

    private void mythicSpawned(String mob, Location at) {
        for (Armed a : armed(Kind.MYTHIC)) {
            if (!same(a.trigger().value, mob) || at.getWorld() == null) continue;
            double r = a.trigger().radius != null && a.trigger().radius > 0 ? a.trigger().radius : 24;
            List<Player> viewers = new ArrayList<>();
            Player nearest = null;
            double best = Double.MAX_VALUE;
            for (Player o : at.getWorld().getPlayers()) {
                double d = o.getLocation().distanceSquared(at);
                if (d > r * r || !allowed(a, o)) continue;
                viewers.add(o);
                if (d < best) {
                    best = d;
                    nearest = o;
                }
            }
            if (nearest == null) continue;
            play(a, viewers, where(a, nearest.getLocation(), at));
            return;
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        inside.remove(event.getPlayer().getUniqueId());
    }

    /** Stops listening for the optional plugins' events. */
    public void shutdown() {
        registerMythic(false);
        saveCooldownsNow();
    }

    // ------------------------------------------------------------------ seen.yml, cooldowns.yml

    private void loadSeen() {
        if (!seenFile.isFile()) return;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(seenFile);
        for (String key : y.getKeys(false)) {
            try {
                seen(UUID.fromString(key)).addAll(y.getStringList(key));
            } catch (IllegalArgumentException ignored) {
                // Not a player id.
            }
        }
    }

    private void saveSeen() {
        YamlConfiguration y = new YamlConfiguration();
        for (Map.Entry<UUID, Set<String>> e : seen.entrySet()) {
            if (!e.getValue().isEmpty()) y.set(e.getKey().toString(), new ArrayList<>(e.getValue()));
        }
        write(seenFile, y.saveToString());
    }

    private void loadCooldowns() {
        if (!cooldownFile.isFile()) return;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(cooldownFile);
        for (String key : y.getKeys(false)) {
            ConfigurationSection s = y.getConfigurationSection(key);
            if (s == null) continue;
            try {
                Map<String, Long> m = new ConcurrentHashMap<>();
                for (String trigger : s.getKeys(false)) m.put(trigger.replace(',', '.'), s.getLong(trigger));
                cooldowns.put(UUID.fromString(key), m);
            } catch (IllegalArgumentException ignored) {
                // Not a player id.
            }
        }
    }

    private String cooldownText() {
        YamlConfiguration y = new YamlConfiguration();
        for (Map.Entry<UUID, Map<String, Long>> e : cooldowns.entrySet()) {
            for (Map.Entry<String, Long> t : new HashMap<>(e.getValue()).entrySet()) {
                // A scene id may hold a dot, which YAML paths split on.
                y.set(e.getKey() + "." + t.getKey().replace('.', ','), t.getValue());
            }
        }
        return y.saveToString();
    }

    private void saveCooldowns() {
        write(cooldownFile, cooldownText());
    }

    private void saveCooldownsNow() {
        unwritten(cooldownFile).set(cooldownText());
        flush(cooldownFile);
    }

    /**
     * Writes off the main thread, newest text last. Two triggers firing at once
     * used to start two writes of one file that raced each other, so an older
     * copy could land last and a "once" scene play again after a restart. Each
     * write now takes whatever is newest at the moment it holds the file.
     */
    private void write(File f, String text) {
        boolean idle = unwritten(f).getAndSet(text) == null;
        if (!plugin.isEnabled()) {
            flush(f);
        } else if (idle) {
            Tasks.async(plugin, () -> flush(f));
        }
    }

    private AtomicReference<String> unwritten(File f) {
        return unwritten.computeIfAbsent(f.getPath(), k -> new AtomicReference<>());
    }

    private void flush(File f) {
        AtomicReference<String> slot = unwritten(f);
        synchronized (slot) {
            String text = slot.getAndSet(null);
            if (text != null) writeNow(f, text);
        }
    }

    private void writeNow(File f, String text) {
        try {
            f.getParentFile().mkdirs();
            File part = new File(f.getPath() + ".part");
            java.nio.file.Files.writeString(part.toPath(), text);
            java.nio.file.Files.move(part.toPath(), f.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException ex) {
            plugin.getLogger().warning("Could not write data/" + f.getName() + ": " + ex.getMessage());
        }
    }

    /** Forgets every "once" a player has used up, for a scene or (null) all of them. */
    public int reset(UUID player, String scene) {
        Set<String> s = seen.get(player);
        if (s == null) return 0;
        int before = s.size();
        if (scene == null) s.clear();
        else s.removeIf(k -> k.startsWith(scene + "#"));
        saveSeen();
        Map<String, Long> c = cooldowns.get(player);
        if (c != null) {
            if (scene == null) c.clear();
            else c.keySet().removeIf(k -> k.startsWith(scene + "#"));
            saveCooldowns();
        }
        return before - s.size();
    }

    /** Names as typed, colours and case aside, for matching an NPC by name. */
    private static final class Text {
        static String plainName(String s) {
            if (s == null) return "";
            return org.bukkit.ChatColor.stripColor(s.replace('&', '§')).trim();
        }
    }
}
