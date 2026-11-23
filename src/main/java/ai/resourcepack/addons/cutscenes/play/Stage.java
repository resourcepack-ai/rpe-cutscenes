package ai.resourcepack.addons.cutscenes.play;

import ai.resourcepack.common.scheduler.Tasks;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.Collection;

/**
 * The entities a run stands up: cameras and the hosts models ride on. Every
 * one is tagged, never saved with the chunk, and hidden from everybody but its
 * audience, so a crash leaves nothing behind that the next start does not sweep.
 */
public final class Stage {
    private Stage() {
    }

    /** The scoreboard tag on everything a run spawns. */
    public static final String TAG = "rpecutscenes";

    public static boolean isOurs(Entity entity) {
        return entity.getScoreboardTags().contains(TAG);
    }

    /**
     * An invisible item display at {@code at}, shown to {@code audience} only
     * (null: to everybody), gliding two ticks between moves.
     */
    public static ItemDisplay display(Plugin plugin, Location at, Collection<? extends Player> audience) {
        World world = at.getWorld();
        ItemDisplay display = world.spawn(at, ItemDisplay.class, d -> {
            d.setPersistent(false);
            d.addScoreboardTag(TAG);
            d.setBillboard(Display.Billboard.FIXED);
            if (audience != null) d.setVisibleByDefault(false);
            glide(d, 2);
        });
        if (audience != null) {
            for (Player p : audience) p.showEntity(plugin, display);
        }
        return display;
    }

    /** A display's teleport duration, on servers that have one (1.20.2+). */
    public static void glide(Display display, int ticks) {
        try {
            display.setTeleportDuration(Math.max(0, Math.min(59, ticks)));
        } catch (NoSuchMethodError ignored) {
            // Older than 1.20.2: displays jump.
        }
    }

    /** Moves an entity, the Folia way where that is needed. */
    public static void move(Entity entity, Location to) {
        if (Tasks.folia()) {
            Tasks.teleport(entity, to);
        } else {
            entity.teleport(to);
        }
    }
}
