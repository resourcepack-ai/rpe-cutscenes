package ai.resourcepack.addons.cutscenes.text;

import org.bukkit.Material;
import org.bukkit.configuration.file.FileConfiguration;

import java.util.Locale;
import java.util.logging.Logger;

/** config.yml, read once per load and clamped where a number has a hard limit. */
public final class Settings {
    /** The largest area anybody may ask for, whatever config.yml says: the editor draws every block of it. */
    public static final int[] HARD_MAX = {256, 128, 256};

    private final int[] maxSize;
    private final boolean editEnabled;
    private final String editUrl;
    private final String subtitleStyle;
    private final double lettersPerTick;
    private final int voiceEvery;
    private final int dialogPauseSeconds;
    private final Material wand;
    private final boolean updateCheck;

    public Settings(FileConfiguration c, Logger log) {
        maxSize = new int[]{
                clamp(c.getInt("area.max-size.x", 128), 1, HARD_MAX[0]),
                clamp(c.getInt("area.max-size.y", 96), 1, HARD_MAX[1]),
                clamp(c.getInt("area.max-size.z", 128), 1, HARD_MAX[2]),
        };
        editEnabled = c.getBoolean("edit.enabled", true);
        editUrl = c.getString("edit.url", "https://studio.resourcepack.ai");
        String style = c.getString("subtitle-style", "actionbar").toLowerCase(Locale.ROOT);
        if (!style.equals("actionbar") && !style.equals("title")) {
            log.warning("subtitle-style: " + style + " is not actionbar or title. Using actionbar.");
            style = "actionbar";
        }
        subtitleStyle = style;
        lettersPerTick = Math.max(0.1, c.getDouble("typewriter.letters-per-tick", 1.0));
        voiceEvery = Math.max(1, c.getInt("typewriter.voice-every", 2));
        dialogPauseSeconds = Math.max(5, c.getInt("dialog-pause-timeout", 120));
        Material m = Material.matchMaterial(c.getString("wand.item", "blaze_rod"));
        if (m == null || !m.isItem() || m.isAir()) {
            log.warning("wand.item is not an item. Using a blaze rod.");
            m = Material.BLAZE_ROD;
        }
        wand = m;
        updateCheck = c.getBoolean("update-check", true);
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    public int[] maxSize() {
        return maxSize.clone();
    }

    public boolean editEnabled() {
        return editEnabled;
    }

    public String editUrl() {
        return editUrl;
    }

    /** {@code actionbar} or {@code title}. */
    public String subtitleStyle() {
        return subtitleStyle;
    }

    public double lettersPerTick() {
        return lettersPerTick;
    }

    public int voiceEvery() {
        return voiceEvery;
    }

    public int dialogPauseSeconds() {
        return dialogPauseSeconds;
    }

    public Material wand() {
        return wand;
    }

    public boolean updateCheck() {
        return updateCheck;
    }
}
