package ai.resourcepack.addons.cutscenes.trigger;

import ai.resourcepack.addons.cutscenes.CutscenesPlugin;
import ai.resourcepack.addons.cutscenes.scene.Scenes;
import ai.resourcepack.addons.cutscenes.wire.SceneWire;
import ai.resourcepack.common.scheduler.Tasks;
import org.bukkit.Location;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.EquipmentSlot;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Scenes that start on their own: a player walking into a region of the area,
 * a player joining, a player right-clicking an entity tagged
 * {@code cutscene:<scene id>}.
 *
 * <p>A region fires on the way IN, so standing in it does not replay the scene
 * every step. A trigger marked {@code once} is remembered per player in
 * {@code data/seen.yml}, keyed by scene and trigger index, across restarts.
 */
public final class Triggers implements Listener {

    private record Armed(SceneWire.Scene scene, SceneWire.Trigger trigger, int index) {
        String key() {
            return scene.id + "#" + index;
        }
    }

    private final CutscenesPlugin plugin;
    private final File seenFile;
    private final Map<UUID, Set<String>> seen = new ConcurrentHashMap<>();
    /** Per player, the region triggers they are standing in now. */
    private final Map<UUID, Set<String>> inside = new ConcurrentHashMap<>();
    private volatile List<Armed> regions = List.of();
    private volatile List<Armed> joins = List.of();
    private volatile List<Armed> entities = List.of();

    public Triggers(CutscenesPlugin plugin) {
        this.plugin = plugin;
        this.seenFile = new File(plugin.getDataFolder(), "data/seen.yml");
        loadSeen();
    }

    /** Re-reads every scene's triggers. Call after the scenes change. */
    public void rebuild() {
        List<Armed> r = new ArrayList<>();
        List<Armed> j = new ArrayList<>();
        List<Armed> e = new ArrayList<>();
        for (Scenes.Entry entry : plugin.scenes().all()) {
            SceneWire.Scene s = entry.scene();
            if (s.settings == null || s.settings.triggers == null) continue;
            int i = 0;
            for (SceneWire.Trigger t : s.settings.triggers) {
                if (t != null && t.kind != null) {
                    Armed a = new Armed(s, t, i);
                    switch (t.kind) {
                        case "region" -> {
                            if (t.region != null && t.region.min != null && t.region.max != null) r.add(a);
                        }
                        case "join" -> j.add(a);
                        case "entity" -> e.add(a);
                        default -> {
                        }
                    }
                }
                i++;
            }
        }
        regions = r;
        joins = j;
        entities = e;
    }

    private void fire(Armed a, Player p) {
        SceneWire.Trigger t = a.trigger();
        if (t.permission != null && !t.permission.isBlank() && !p.hasPermission(t.permission)) return;
        if (plugin.runs().runOf(p).isPresent()) return;
        if (t.once && seen(p.getUniqueId()).contains(a.key())) return;
        List<Player> viewers = new ArrayList<>();
        viewers.add(p);
        if ("nearby".equals(t.who)) {
            double r = t.radius != null && t.radius > 0 ? t.radius : 8;
            for (Player o : p.getWorld().getPlayers()) {
                if (o.equals(p) || o.getLocation().distanceSquared(p.getLocation()) > r * r) continue;
                if (plugin.runs().runOf(o).isPresent()) continue;
                if (t.permission != null && !t.permission.isBlank() && !o.hasPermission(t.permission)) continue;
                if (t.once && seen(o.getUniqueId()).contains(a.key())) continue;
                viewers.add(o);
            }
        }
        if (plugin.runs().play(a.scene().id, viewers).isPresent() && t.once) {
            for (Player v : viewers) seen(v.getUniqueId()).add(a.key());
            saveSeen();
        }
    }

    private Set<String> seen(UUID id) {
        return seen.computeIfAbsent(id, k -> ConcurrentHashMap.newKeySet());
    }

    // ------------------------------------------------------------------ listeners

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
        List<Armed> list = regions;
        if (list.isEmpty()) return;
        if (plugin.runs().runOf(p).isPresent()) return;
        Set<String> was = inside.computeIfAbsent(p.getUniqueId(), k -> new HashSet<>());
        String world = to.getWorld() == null ? "" : to.getWorld().getName();
        for (Armed a : list) {
            SceneWire.Scene s = a.scene();
            boolean in = false;
            if (world.equals(s.area.world)) {
                double x = to.getX() - s.area.min[0];
                double y = to.getY() - s.area.min[1];
                double z = to.getZ() - s.area.min[2];
                SceneWire.Box b = a.trigger().region;
                in = x >= Math.min(b.min[0], b.max[0]) && x <= Math.max(b.min[0], b.max[0])
                        && y >= Math.min(b.min[1], b.max[1]) && y <= Math.max(b.min[1], b.max[1])
                        && z >= Math.min(b.min[2], b.max[2]) && z <= Math.max(b.min[2], b.max[2]);
            }
            if (in && was.add(a.key())) fire(a, p);
            else if (!in) was.remove(a.key());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        Player p = event.getPlayer();
        if (joins.isEmpty()) return;
        // A moment after joining, once the stranded-state check and the resource packs have had their turn.
        Tasks.onLater(plugin, p, () -> {
            if (!p.isOnline()) return;
            for (Armed a : joins) {
                if (plugin.runs().runOf(p).isPresent()) return;
                fire(a, p);
            }
        }, 40L);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onInteract(PlayerInteractEntityEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) return;
        Entity e = event.getRightClicked();
        for (String tag : e.getScoreboardTags()) {
            if (!tag.startsWith("cutscene:")) continue;
            String id = tag.substring("cutscene:".length());
            for (Armed a : entities) {
                if (a.scene().id.equals(id)) {
                    fire(a, event.getPlayer());
                    return;
                }
            }
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        inside.remove(event.getPlayer().getUniqueId());
    }

    // ------------------------------------------------------------------ seen.yml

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
        String text = y.saveToString();
        Tasks.async(plugin, () -> {
            try {
                seenFile.getParentFile().mkdirs();
                File part = new File(seenFile.getPath() + ".part");
                java.nio.file.Files.writeString(part.toPath(), text);
                java.nio.file.Files.move(part.toPath(), seenFile.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException ex) {
                plugin.getLogger().warning("Could not write data/seen.yml: " + ex.getMessage());
            }
        });
    }

    /** Forgets every "once" a player has used up, for a scene or (null) all of them. */
    public int reset(UUID player, String scene) {
        Set<String> s = seen.get(player);
        if (s == null) return 0;
        int before = s.size();
        if (scene == null) s.clear();
        else s.removeIf(k -> k.startsWith(scene + "#"));
        saveSeen();
        return before - s.size();
    }
}
