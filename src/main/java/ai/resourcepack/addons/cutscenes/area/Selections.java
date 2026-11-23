package ai.resourcepack.addons.cutscenes.area;

import ai.resourcepack.addons.cutscenes.CutscenesPlugin;
import ai.resourcepack.addons.cutscenes.text.Text;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The area a player has chosen: two corners, set with the wand (left-click
 * one, right-click the other) or {@code /cutscene pos1|pos2} at their feet.
 * When they have not chosen one here and WorldEdit is installed, their
 * WorldEdit selection is used instead, read by reflection so WorldEdit is
 * never needed.
 *
 * <p>While a player holds the wand with a selection, its box is drawn in
 * particles for them alone and its size is in their action bar.
 */
public final class Selections implements Listener {

    /** An area: a world and two corners, min and max, in block coordinates, corners included. */
    public record Box(String world, int[] min, int[] max) {
        public int[] size() {
            return new int[]{max[0] - min[0] + 1, max[1] - min[1] + 1, max[2] - min[2] + 1};
        }

        public long volume() {
            int[] s = size();
            return (long) s[0] * s[1] * s[2];
        }

        static Box of(String world, int[] a, int[] b) {
            return new Box(world,
                    new int[]{Math.min(a[0], b[0]), Math.min(a[1], b[1]), Math.min(a[2], b[2])},
                    new int[]{Math.max(a[0], b[0]), Math.max(a[1], b[1]), Math.max(a[2], b[2])});
        }
    }

    private static final class Corners {
        String world;
        int[] one;
        int[] two;
    }

    private final CutscenesPlugin plugin;
    private final NamespacedKey wandKey;
    private final Map<UUID, Corners> corners = new ConcurrentHashMap<>();

    public Selections(CutscenesPlugin plugin) {
        this.plugin = plugin;
        this.wandKey = new NamespacedKey(plugin, "wand");
    }

    public ItemStack wand() {
        ItemStack stack = new ItemStack(plugin.settings().wand());
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(Text.legacy(plugin.messages().component("wand-name")));
            meta.setLore(List.of(Text.legacy(plugin.messages().component("wand-lore-1")),
                    Text.legacy(plugin.messages().component("wand-lore-2"))));
            meta.getPersistentDataContainer().set(wandKey, PersistentDataType.BYTE, (byte) 1);
            stack.setItemMeta(meta);
        }
        return stack;
    }

    public boolean isWand(ItemStack stack) {
        if (stack == null || !stack.hasItemMeta()) return false;
        ItemMeta meta = stack.getItemMeta();
        return meta != null && meta.getPersistentDataContainer().has(wandKey, PersistentDataType.BYTE);
    }

    /** Sets corner one (true) or two (false). */
    public void set(Player p, boolean first, Block block) {
        Corners c = corners.computeIfAbsent(p.getUniqueId(), k -> new Corners());
        String world = block.getWorld().getName();
        if (c.world != null && !c.world.equals(world)) {
            c.one = null;
            c.two = null;
        }
        c.world = world;
        int[] pos = {block.getX(), block.getY(), block.getZ()};
        if (first) c.one = pos;
        else c.two = pos;
        String key = first ? "pos1" : "pos2";
        plugin.messages().send(p, key, "x", String.valueOf(pos[0]), "y", String.valueOf(pos[1]), "z", String.valueOf(pos[2]));
        own(p).ifPresent(box -> sizeLine(p, box));
    }

    /** The wand selection, complete. */
    private Optional<Box> own(Player p) {
        Corners c = corners.get(p.getUniqueId());
        if (c == null || c.one == null || c.two == null) return Optional.empty();
        return Optional.of(Box.of(c.world, c.one, c.two));
    }

    /** The player's selection: the wand's, else WorldEdit's. */
    public Optional<Box> get(Player p) {
        Optional<Box> own = own(p);
        return own.isPresent() ? own : worldEdit(p);
    }

    /** Whether a box fits the configured size cap. */
    public boolean fits(Box box) {
        int[] s = box.size();
        int[] max = plugin.settings().maxSize();
        return s[0] <= max[0] && s[1] <= max[1] && s[2] <= max[2];
    }

    private void sizeLine(Player p, Box box) {
        int[] s = box.size();
        int[] max = plugin.settings().maxSize();
        String key = fits(box) ? "selection-size" : "selection-too-big";
        Text.actionBar(p, plugin.messages().component(key,
                "x", String.valueOf(s[0]), "y", String.valueOf(s[1]), "z", String.valueOf(s[2]),
                "blocks", String.valueOf(box.volume()),
                "mx", String.valueOf(max[0]), "my", String.valueOf(max[1]), "mz", String.valueOf(max[2])));
    }

    // ------------------------------------------------------------------ WorldEdit, by reflection

    private Optional<Box> worldEdit(Player p) {
        Plugin we = Bukkit.getPluginManager().getPlugin("WorldEdit");
        if (we == null || !we.isEnabled()) return Optional.empty();
        try {
            Object session = we.getClass().getMethod("getSession", Player.class).invoke(we, p);
            Object weWorld = session.getClass().getMethod("getSelectionWorld").invoke(session);
            if (weWorld == null) return Optional.empty();
            Method getSelection = null;
            for (Method m : session.getClass().getMethods()) {
                if (m.getName().equals("getSelection") && m.getParameterCount() == 1) getSelection = m;
            }
            if (getSelection == null) return Optional.empty();
            Object region = getSelection.invoke(session, weWorld);
            int[] min = vector(region.getClass().getMethod("getMinimumPoint").invoke(region));
            int[] max = vector(region.getClass().getMethod("getMaximumPoint").invoke(region));
            String name = (String) weWorld.getClass().getMethod("getName").invoke(weWorld);
            if (min == null || max == null || Bukkit.getWorld(name) == null) return Optional.empty();
            return Optional.of(Box.of(name, min, max));
        } catch (ReflectiveOperationException | RuntimeException e) {
            // No selection (WorldEdit throws IncompleteRegionException), or a WorldEdit this cannot read.
            return Optional.empty();
        }
    }

    private static int[] vector(Object v) throws ReflectiveOperationException {
        if (v == null) return null;
        int[] out = new int[3];
        String[][] names = {{"x", "getBlockX", "getX"}, {"y", "getBlockY", "getY"}, {"z", "getBlockZ", "getZ"}};
        for (int i = 0; i < 3; i++) {
            Object n = null;
            for (String name : names[i]) {
                try {
                    n = v.getClass().getMethod(name).invoke(v);
                    break;
                } catch (NoSuchMethodException ignored) {
                    // Older or newer WorldEdit: the next spelling.
                }
            }
            if (!(n instanceof Number num)) return null;
            out[i] = (int) Math.floor(num.doubleValue());
        }
        return out;
    }

    // ------------------------------------------------------------------ the wand

    @EventHandler(priority = EventPriority.LOW)
    public void onClick(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND || !isWand(event.getItem())) return;
        Player p = event.getPlayer();
        if (!p.hasPermission("cutscenes.wand")) return;
        Block block = event.getClickedBlock();
        if (block == null) return;
        if (event.getAction() == Action.LEFT_CLICK_BLOCK) {
            event.setCancelled(true);
            set(p, true, block);
        } else if (event.getAction() == Action.RIGHT_CLICK_BLOCK) {
            event.setCancelled(true);
            set(p, false, block);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        corners.remove(event.getPlayer().getUniqueId());
    }

    /** Every half second: the box and its size for each player holding the wand. Global thread. */
    public void drawHeld() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (!isWand(p.getInventory().getItemInMainHand())) continue;
            Optional<Box> box = get(p);
            if (box.isEmpty() || !box.get().world().equals(p.getWorld().getName())) continue;
            outline(p, box.get(), fits(box.get()) ? Color.fromRGB(0x3670f8) : Color.fromRGB(0xff5c5c));
            sizeLine(p, box.get());
        }
    }

    /** Draws a box's edges in particles for one player. */
    public static void outline(Player p, Box box, Color color) {
        World w = p.getWorld();
        double x0 = box.min()[0];
        double y0 = box.min()[1];
        double z0 = box.min()[2];
        double x1 = box.max()[0] + 1;
        double y1 = box.max()[1] + 1;
        double z1 = box.max()[2] + 1;
        double longest = Math.max(x1 - x0, Math.max(y1 - y0, z1 - z0));
        double step = Math.max(0.5, longest / 48);
        Particle.DustOptions dust = new Particle.DustOptions(color, 1.2f);
        double[][] edges = {
                {x0, y0, z0, x1, y0, z0}, {x0, y1, z0, x1, y1, z0}, {x0, y0, z1, x1, y0, z1}, {x0, y1, z1, x1, y1, z1},
                {x0, y0, z0, x0, y1, z0}, {x1, y0, z0, x1, y1, z0}, {x0, y0, z1, x0, y1, z1}, {x1, y0, z1, x1, y1, z1},
                {x0, y0, z0, x0, y0, z1}, {x1, y0, z0, x1, y0, z1}, {x0, y1, z0, x0, y1, z1}, {x1, y1, z0, x1, y1, z1},
        };
        Location eye = p.getLocation();
        for (double[] e : edges) {
            double len = Math.sqrt(Math.pow(e[3] - e[0], 2) + Math.pow(e[4] - e[1], 2) + Math.pow(e[5] - e[2], 2));
            int n = Math.max(1, (int) Math.ceil(len / step));
            for (int i = 0; i <= n; i++) {
                double u = (double) i / n;
                Location l = new Location(w, e[0] + (e[3] - e[0]) * u, e[1] + (e[4] - e[1]) * u, e[2] + (e[5] - e[2]) * u);
                if (l.distanceSquared(eye) > 160 * 160) continue;
                p.spawnParticle(Particle.DUST, l, 1, 0, 0, 0, 0, dust);
            }
        }
    }
}
