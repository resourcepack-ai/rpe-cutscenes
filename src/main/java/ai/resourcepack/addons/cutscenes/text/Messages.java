package ai.resourcepack.addons.cutscenes.text;

import net.kyori.adventure.text.Component;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;

/**
 * Every player-facing line, from {@code messages:} in config.yml, MiniMessage
 * with {@code {name}} placeholders. A key the server's file lacks falls back to
 * the default in the jar, so an old config never shows a raw key.
 */
public final class Messages {
    private final ConfigurationSection own;
    private final ConfigurationSection defaults;

    public Messages(FileConfiguration config) {
        this.own = config.getConfigurationSection("messages");
        this.defaults = config.getDefaults() == null ? null : config.getDefaults().getConfigurationSection("messages");
    }

    public String raw(String key) {
        String s = own == null ? null : own.getString(key);
        if (s == null && defaults != null) s = defaults.getString(key);
        return s == null ? key : s;
    }

    /** The line, with each value escaped: a scene id or a player name is never markup. */
    public Component component(String key, String... pairs) {
        return Text.mm(fill(key, pairs));
    }

    public void send(CommandSender to, String key, String... pairs) {
        if (to == null) return;
        String s = raw(key);
        if (s.isEmpty()) return;
        Text.send(to, component(key, pairs));
    }

    private String fill(String key, String... pairs) {
        String s = raw(key);
        if (s.contains("{prefix}") && !key.equals("prefix")) s = s.replace("{prefix}", raw("prefix"));
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            String value = pairs[i + 1] == null ? "" : pairs[i + 1];
            s = s.replace("{" + pairs[i] + "}", Text.MM.escapeTags(value));
        }
        return s;
    }
}
